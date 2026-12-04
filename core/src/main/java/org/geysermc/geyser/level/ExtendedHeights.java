/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.level;

import java.util.ArrayList;
import java.util.List;

/**
 * Works out how tall every Bedrock dimension (overworld, nether, end) has to be
 * so that the numbers
 * Geyser uses agree with the Java server <b>and</b> with the BuildLimitChanger
 * (BLC) config of the
 * Bedrock client.
 * <p>
 * How the Bedrock client learns a dimension's height:
 * <ul>
 * <li>Overworld: either from a DimensionData packet (the vanilla client only
 * accepts -512..512 there),
 * or from its own hard-coded default, which BLC patches.</li>
 * <li>Nether and End: only from the hard-coded default (BLC). Vanilla Bedrock
 * has no data-driven
 * height for them, so the server can never send these numbers - they have to
 * match the BLC config.</li>
 * </ul>
 * Everything in here is therefore about keeping Geyser's own numbers (chunk
 * size, biome count of empty
 * chunks, sub-chunk offsets) identical to what the client was configured with.
 */
public final class ExtendedHeights {

    public static final int JAVA_LIMIT_MIN_Y = -2032;
    public static final int JAVA_LIMIT_MAX_Y = 2032;

    public static final int PACKET_LIMIT_MIN_Y = -512;
    public static final int PACKET_LIMIT_MAX_Y = 512;

    /**
     * A vanilla Java nether is 256 blocks tall (0..256) while Bedrock's is 128
     * (0..128). As long as the Java
     * nether does not go beyond what vanilla Java has, the Bedrock nether is left
     * alone.
     */
    private static final int VANILLA_JAVA_NETHER_MAX_Y = 2032;

    /**
     * Section names BuildLimitChanger uses in its config.ini, indexed by Bedrock
     * dimension id.
     */
    private static final String[] BLC_SECTION = { "Overworld", "Nether", "TheEnd" };
    private static final String[] DISPLAY_NAME = { "Overworld", "Nether", "End" };

    private ExtendedHeights() {
    }

    /**
     * @param javaDimensions every Java dimension type the server sent (an empty
     *                       collection is fine)
     * @return the Bedrock dimensions, indexed by Bedrock dimension id: [0]
     *         overworld, [1] nether, [2] end.
     *         A slot holds the vanilla constant (same instance as
     *         {@link BedrockDimension#OVERWORLD} etc.) when
     *         nothing has to be extended, so default servers behave exactly as
     *         before.
     */
    public static BedrockDimension[] compute(Iterable<JavaDimension> javaDimensions) {
        // For each Bedrock dimension id: the union of all Java dimension types that map
        // to it.
        int[] javaMin = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE };
        int[] javaMax = { Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
        for (JavaDimension dimension : javaDimensions) {
            int id = dimension.bedrockId();
            if (id < 0 || id >= javaMin.length) {
                continue;
            }
            javaMin[id] = Math.min(javaMin[id], dimension.minY());
            javaMax[id] = Math.max(javaMax[id], dimension.minY() + dimension.height());
        }

        BedrockDimension[] result = new BedrockDimension[javaMin.length];
        for (int id = 0; id < result.length; id++) {
            result[id] = extend(vanilla(id), id, javaMin[id], javaMax[id]);
        }
        return result;
    }

    private static BedrockDimension extend(BedrockDimension vanilla, int id, int javaMin, int javaMax) {
        if (javaMin > javaMax) {
            return vanilla; // no Java dimension type maps to this Bedrock dimension
        }
        if (id == BedrockDimension.DEFAULT_NETHER_ID && javaMin >= 0 && javaMax <= VANILLA_JAVA_NETHER_MAX_Y) {
            return vanilla; // vanilla-sized Java nether: keep Bedrock's own 128 block nether
        }

        // Never smaller than vanilla Bedrock, never beyond what a Java dimension type
        // can be.
        int minY = Math.max(Math.min(vanilla.minY(), javaMin), JAVA_LIMIT_MIN_Y);
        int maxY = Math.min(Math.max(vanilla.maxY(), javaMax), JAVA_LIMIT_MAX_Y);
        if (minY == vanilla.minY() && maxY == vanilla.maxY()) {
            return vanilla;
        }
        return new BedrockDimension(minY, maxY - minY, vanilla.doUpperHeightWarn(), id);
    }

    private static BedrockDimension vanilla(int id) {
        return switch (id) {
            case BedrockDimension.DEFAULT_NETHER_ID -> BedrockDimension.THE_NETHER;
            case BedrockDimension.END_ID -> BedrockDimension.THE_END;
            default -> BedrockDimension.OVERWORLD;
        };
    }

    /**
     * Whether the extended overworld may be announced to the client with a
     * DimensionData packet.
     * Outside -512..512 the vanilla client refuses it, so nothing must be sent and
     * the client has to
     * get the range from its BuildLimitChanger config instead.
     */
    public static boolean fitsDimensionData(BedrockDimension overworld) {
        return overworld != BedrockDimension.OVERWORLD
                && overworld.minY() >= PACKET_LIMIT_MIN_Y
                && overworld.maxY() <= PACKET_LIMIT_MAX_Y;
    }

    /**
     * @return one line per dimension that differs from vanilla Bedrock, saying what
     *         the client has to use
     */
    public static List<String> describe(BedrockDimension[] dimensions) {
        List<String> lines = new ArrayList<>();
        for (int id = 0; id < dimensions.length; id++) {
            BedrockDimension dimension = dimensions[id];
            if (dimension == vanilla(id)) {
                continue;
            }

            String range = "Y " + dimension.minY() + " to " + dimension.maxY();
            String blc = "BuildLimitChanger config.ini -> [" + BLC_SECTION[id] + "] min=" + dimension.minY()
                    + " max=" + dimension.maxY();
            String prefix = "[ExtendedHeight] " + DISPLAY_NAME[id] + " " + range;

            if (id == BedrockDimension.OVERWORLD_ID && fitsDimensionData(dimension)) {
                lines.add(prefix + " is sent to the client in a DimensionData packet. Keep " + blc + " the same.");
            } else if (id == BedrockDimension.OVERWORLD_ID) {
                lines.add(prefix + " is outside Bedrock's DimensionData limit (" + PACKET_LIMIT_MIN_Y + ".."
                        + PACKET_LIMIT_MAX_Y
                        + "), so no packet is sent. The client must already use exactly this range: " + blc);
            } else {
                String note = id == BedrockDimension.END_ID && BedrockDimension.isCustomBedrockNetherId()
                        ? " (also used by the Nether because above-bedrock-nether-building is on)"
                        : "";
                lines.add(prefix + note
                        + ": the server cannot tell Bedrock this. The client must already use exactly this range: "
                        + blc);
            }
        }
        return lines;
    }
}