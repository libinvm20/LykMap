package com.lykcloud.lykmap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Called only on the server thread. All reads stay inside the loaded LevelChunk. */
final class Terrain {
    static TileStore.Sample sample(LevelChunk chunk, String dimension) {
        var cp = chunk.getPos();
        var pos = new BlockPos.MutableBlockPos();
        int[] colors = new int[256];
        short[] heights = new short[256];
        int min = chunk.getMinY();
        boolean nether = dimension.equals("nether");
        for (int i=0; i<256; i++) {
            int x = cp.getMinBlockX() + i%16;
            int z = cp.getMinBlockZ() + i/16;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            if (nether) {
                // Skip contiguous roof material until reaching the first open space.
                y = Math.min(y, 120);
                while (y > min && !chunk.getBlockState(pos.set(x,y,z)).isAir()) y--;
            }
            for (; y >= min; y--) {
                var state = chunk.getBlockState(pos.set(x,y,z));
                if (state.isAir()) continue;
                MapColor map = state.getMapColor(chunk, pos);
                if (map == MapColor.NONE) continue;
                int rgb = map.col;
                if (map == MapColor.GRASS || map == MapColor.PLANT || map == MapColor.WATER) {
                    Biome biome = chunk.getBiome(x,y,z).value();
                    if (map == MapColor.WATER) {
                        int depth = y - chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                        rgb = blend(biome.getWaterColor(),0x102953,Math.clamp(depth*3,0,47));
                    } else {
                        rgb = vegetation(biome, map == MapColor.GRASS, x, z);
                    }
                }
                if (state.getBlock() == Blocks.LAVA) rgb = 0xff6616;
                colors[i] = 0xff000000 | rgb;
                heights[i] = (short)y;
                break;
            }
        }
        return new TileStore.Sample(dimension, cp.x(), cp.z(), colors, heights);
    }

    // Dedicated servers do not load the client's foliage/grass colormap textures.
    private static int vegetation(Biome biome, boolean grass, int x, int z) {
        var effects = biome.getSpecialEffects();
        float t = Math.clamp(biome.getBaseTemperature(),0f,1f);
        int base = biome.hasPrecipitation()
                ? blend(0x84a69b,0x82b345,(int)(100*t)) : 0xb7b45d;
        if (grass) return effects.grassColorModifier().modifyColor(x,z,effects.grassColorOverride().orElse(base));
        return effects.foliageColorOverride().orElse(blend(base,0x144c2c,46));
    }

    private static int blend(int a, int b, int weight) {
        int c = 0;
        for (int n=0; n<24; n+=8)
            c |= ((((a>>n)&255)*(100-weight) + ((b>>n)&255)*weight)/100) << n;
        return c;
    }
}
