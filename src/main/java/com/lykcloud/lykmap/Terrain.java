package com.lykcloud.lykmap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Live chunks stay on the server thread. The tile worker only sees detached saved sections. */
final class Terrain {
    static TileStore.Sample sample(ChunkAccess chunk, String dimension) {
        var cp = chunk.getPos();
        var pos = new BlockPos.MutableBlockPos();
        int[] colors = new int[256];
        short[] heights = new short[256];
        int min = chunk.getMinY();
        boolean nether = dimension.equals("nether");
        Biome last = null;
        Palette palette = null;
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
                    var holder = chunk.getBiome(x,y,z);
                    Biome biome = holder.value();
                    if (map == MapColor.WATER) {
                        int depth = y - chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                        rgb = blend(biome.getWaterColor(),0x102953,Math.clamp(depth*3,0,47));
                    } else {
                        if (last != biome) {
                            last = biome;
                            palette = palette(holder.getRegisteredName(),biome.getBaseTemperature(),biome.hasPrecipitation());
                        }
                        rgb = vegetation(biome, palette, map == MapColor.GRASS, x, z);
                    }
                }
                // Species with fixed colors are independent of grass tint.
                var block = state.getBlock();
                if (block == Blocks.LAVA) rgb = 0xff6616;
                else if (block == Blocks.SPRUCE_LEAVES) rgb = 0x619961;
                else if (block == Blocks.BIRCH_LEAVES) rgb = 0x80a755;
                else if (block == Blocks.CHERRY_LEAVES) rgb = 0xf4b5cd;
                else if (block == Blocks.PALE_OAK_LEAVES) rgb = 0x878d76;
                else if (block == Blocks.RED_POPLAR_LEAVES) rgb = 0xb24031;
                else if (block == Blocks.ORANGE_POPLAR_LEAVES) rgb = 0xd67832;
                else if (block == Blocks.YELLOW_POPLAR_LEAVES) rgb = 0xe7b842;
                colors[i] = 0xff000000 | rgb;
                heights[i] = (short)y;
                break;
            }
        }
        return new TileStore.Sample(dimension, cp.x(), cp.z(), colors, heights);
    }

    // Approximate vanilla climate tints without loading client textures on a dedicated server.
    record Palette(int grass, int foliage) {}
    static Palette palette(String name, float temperature, boolean rain) {
        return switch (name) {
            case "minecraft:plains", "minecraft:sunflower_plains", "minecraft:river", "minecraft:beach" ->
                    new Palette(0x91bd59,0x77ab2f);
            case "minecraft:forest", "minecraft:flower_forest", "minecraft:dark_forest", "minecraft:dappled_forest" ->
                    new Palette(0x79c05a,0x59ae30);
            case "minecraft:birch_forest", "minecraft:old_growth_birch_forest" -> new Palette(0x88bb67,0x6ba941);
            case "minecraft:bamboo_jungle", "minecraft:jungle" -> new Palette(0x59c93c,0x30bb0b);
            case "minecraft:sparse_jungle" -> new Palette(0x64c73f,0x3eb80f);
            case "minecraft:taiga", "minecraft:old_growth_spruce_taiga" -> new Palette(0x86b783,0x68a464);
            case "minecraft:old_growth_pine_taiga" -> new Palette(0x86b87f,0x68a55f);
            case "minecraft:swamp", "minecraft:mangrove_swamp" -> new Palette(0x6a7039,0x6a7039);
            case "minecraft:meadow", "minecraft:cherry_grove" -> new Palette(0x83bb6d,0x64a448);
            case "minecraft:savanna", "minecraft:savanna_plateau", "minecraft:windswept_savanna", "minecraft:desert" ->
                    new Palette(0xbfb755,0xaea42a);
            case "minecraft:badlands", "minecraft:wooded_badlands", "minecraft:eroded_badlands" ->
                    new Palette(0x90814d,0x9e814d);
            case "minecraft:snowy_taiga", "minecraft:grove", "minecraft:snowy_plains", "minecraft:frozen_river",
                    "minecraft:ice_spikes", "minecraft:snowy_slopes", "minecraft:snowy_beach" ->
                    new Palette(0x80b497,0x60a17b);
            default -> {
                int t = (int)(100*Math.clamp(temperature,0f,1f));
                int base = rain ? blend(0x80b497,0x86be51,t) : 0xbfb755;
                yield new Palette(base,blend(base,0x305b13,28));
            }
        };
    }

    private static int vegetation(Biome biome, Palette palette, boolean grass, int x, int z) {
        var effects = biome.getSpecialEffects();
        if (grass) return effects.grassColorModifier().modifyColor(x,z,effects.grassColorOverride().orElse(palette.grass));
        return effects.foliageColorOverride().orElse(palette.foliage);
    }

    private static int blend(int a, int b, int weight) {
        int c = 0;
        for (int n=0; n<24; n+=8)
            c |= ((((a>>n)&255)*(100-weight) + ((b>>n)&255)*weight)/100) << n;
        return c;
    }
}
