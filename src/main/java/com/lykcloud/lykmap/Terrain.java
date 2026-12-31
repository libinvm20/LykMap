package com.lykcloud.lykmap;

import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Live chunks stay on the server thread. The tile worker only sees detached saved sections. */
final class Terrain {
    // Canonical immutable block states are shared by live and detached chunks.
    record Appearance(byte kind, String key, boolean partial) {}
    private static final ConcurrentHashMap<BlockState,Appearance> APPEARANCES = new ConcurrentHashMap<>();

    static boolean verticalPlant(String key) {
        return key!=null && (key.startsWith("minecraft:bamboo,") || key.equals("minecraft:bamboo")
                || key.startsWith("minecraft:vine,") || key.equals("minecraft:vine")
                || key.startsWith("minecraft:sugar_cane,") || key.equals("minecraft:sugar_cane"));
    }

    // Deep edits matter only under a tall plant. Most block changes need just
    // the heightmap lookup, with no walk down the column on the server thread.
    static boolean visibleChange(ChunkAccess chunk, BlockPos pos) {
        int top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,pos.getX(),pos.getZ());
        int depth=top-pos.getY();
        if (depth<=ColumnLayers.MAX_DEPTH) return true;
        if (depth>ColumnLayers.PLANT_DEPTH) return false;
        var state=chunk.getBlockState(pos.atY(top));
        return state.is(Blocks.BAMBOO) || state.is(Blocks.VINE) || state.is(Blocks.SUGAR_CANE);
    }

    private static <T extends Comparable<T>> String property(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }

    static Appearance describe(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        var key = new StringBuilder(id.toString());
        // Pack variants and multipart rules can use any state property (for example,
        // leaf litter's segment_amount). Never sample inventories or block entity data.
        for (var p : state.getProperties()) {
            key.append(',').append(p.getName()).append('=').append(property(state,p));
            if (key.length()>SurfaceTile.MAX_STATE) break;
        }
        String name = key.length() <= SurfaceTile.MAX_STATE ? key.toString() : id.toString();
        String path=id.getPath();
        byte kind=material(path);
        return new Appearance(kind,name.length() <= SurfaceTile.MAX_STATE ? name : null,partial(path,kind));
    }

    // These old records used an opaque particle or lacked the plant tint.
    static boolean needsPlantOrFloor(String key) {
        if (key==null || !key.startsWith("minecraft:"))return false;
        return key.startsWith("minecraft:water_cauldron") || key.contains("copper_golem_statue")
                || key.startsWith("minecraft:potted_fern") || key.startsWith("minecraft:decorated_pot")
                || key.startsWith("minecraft:chest,") || key.equals("minecraft:chest")
                || key.contains("_chest,") || key.endsWith("_chest")
                || key.contains("_banner,") || key.endsWith("_banner");
    }

    // Only sample through visible gaps. Stop at roofs, opaque floors and leaf canopies.
    private static boolean partial(String path, int kind) {
        if (kind==3 || kind==13 || kind==20 || kind==22 || path.contains("glass")) return true;
        if (path.endsWith("copper_golem_statue") || path.equals("chest") || path.endsWith("_chest") || path.endsWith("_banner") || path.equals("decorated_pot")
                || path.endsWith("_fence") || path.endsWith("_fence_gate") || path.endsWith("_wall")
                || path.endsWith("_door") || path.endsWith("_trapdoor") || path.endsWith("_torch")
                || path.endsWith("_candle") || path.endsWith("_chain") || path.endsWith("_bars")
                || path.endsWith("_rail") || path.endsWith("_sapling") || path.endsWith("_rod")
                || path.endsWith("_button") || path.endsWith("_pressure_plate") || path.endsWith("_sign")
                || path.endsWith("_roots") || path.endsWith("_mushroom") || path.startsWith("potted_")
                || path.endsWith("_grate") || path.endsWith("_shelf") || path.endsWith("_coral")
                || path.endsWith("_coral_fan") || path.endsWith("_coral_wall_fan") || path.endsWith("_candle_cake")
                || path.endsWith("_amethyst_bud") || path.endsWith("_skull") || path.endsWith("_head")
                || path.endsWith("_lantern") && !path.equals("sea_lantern") && !path.equals("jack_o_lantern"))
            return true;
        return switch(path) {
            case "lantern","chain","torch","candle","rail","ladder","flower_pot","scaffolding",
                    "short_grass","tall_grass","fern","large_fern","bush","sweet_berry_bush","bamboo",
                    "sugar_cane","seagrass","tall_seagrass","vine","dead_bush","lily_pad","lily_of_the_valley",
                    "test_instance_block","cake","candle_cake","comparator","repeater","nether_portal","tripwire_hook","sea_pickle",
                    "turtle_egg","sniffer_egg","glow_lichen","resin_clump","sculk_vein","pale_moss_carpet",
                    "amethyst_cluster","anvil","chipped_anvil","damaged_anvil","attached_melon_stem",
                    "attached_pumpkin_stem","beacon","bell","big_dripleaf","big_dripleaf_stem","brewing_stand",
                    "cactus_flower","campfire","soul_campfire","cave_vines","cave_vines_plant","chorus_flower",
                    "chorus_plant","closed_eyeblossom","open_eyeblossom","cocoa","conduit","crimson_fungus",
                    "dragon_egg","dried_ghast","fire","soul_fire","frogspawn","golden_dandelion","grindstone",
                    "heavy_core","ice_crystal","icicle","mangrove_propagule","melon_stem","nether_sprouts",
                    "pale_hanging_moss","piston","sticky_piston","pitcher_plant","pumpkin_stem","red_shrub",
                    "small_dripleaf","spawner","spore_blossom","sulfur_spike","twisting_vines","twisting_vines_plant",
                    "warped_fungus","weeping_vines","weeping_vines_plant","firefly_bush","short_dry_grass","tall_dry_grass","wither_rose",
                    "torchflower","pitcher_crop","torchflower_crop","cactus","pointed_dripstone",
                    "lever","cobweb","redstone_wire","tripwire","lantern_hanging" -> true;
            default -> false;
        };
    }

    // Stable material IDs shared with the saved surfaces and BlockTextures. Zero is reserved for unsurveyed blocks.
    static byte material(String name) {
        if (name.endsWith("_leaves") || name.endsWith("_wart_block")) return 2;
        if (name.endsWith("_log") || name.endsWith("_stem") || name.endsWith("_wood")) return 10;
        if (name.endsWith("_planks") || name.endsWith("_fence") || name.endsWith("_fence_gate")
                || name.endsWith("_trapdoor") || name.endsWith("_door")) return 6;
        if (name.contains("cobblestone") || name.contains("cobbled_deepslate")) return 8;
        if (name.contains("brick") || name.contains("deepslate_tile")) return 9;
        if (name.contains("glass")) return 16;
        if (name.endsWith("_slab") || name.endsWith("_stairs")) {
            for (String wood : WOODS) if (name.startsWith(wood)) return 6;
            return 7;
        }
        if (name.endsWith("_wool") || name.endsWith("_carpet")) return 17;
        if (name.endsWith("_concrete") || name.contains("terracotta")) return 18;
        if (name.equals("end_stone")) return 4;
        if (name.contains("stone") || name.endsWith("_ore") || name.endsWith("deepslate")) return 7;
        if (name.contains("copper")) return 19;
        if (name.endsWith("_tulip") || name.endsWith("orchid") || name.endsWith("daisy")) return 20;
        return switch (name) {
            case "grass_block", "short_grass", "tall_grass", "fern", "large_fern", "moss_block",
                    "vine", "bush", "sugar_cane", "azalea", "bamboo", "seagrass" -> 1;
            case "water", "bubble_column", "kelp", "kelp_plant" -> 3;
            case "sand", "red_sand" -> 4;
            case "dirt_path", "gravel", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mud" -> 5;
            case "barrel", "bookshelf", "chest", "trapped_chest" -> 6;
            case "granite", "diorite", "andesite", "tuff", "bedrock", "basalt", "obsidian" -> 7;
            case "snow", "snow_block", "powder_snow" -> 11;
            case "lava", "magma_block" -> 12;
            case "wheat", "carrots", "potatoes", "beetroots", "nether_wart" -> 13;
            case "farmland" -> 14;
            case "leaf_litter" -> 22;
            case "netherrack", "crimson_nylium", "warped_nylium", "soul_soil", "soul_sand" -> 15;
            case "ice", "packed_ice", "blue_ice", "frosted_ice" -> 16;
            case "gold_block", "iron_block", "diamond_block", "emerald_block", "netherite_block" -> 19;
            case "poppy", "dandelion", "cornflower", "allium", "azure_bluet", "lilac", "rose_bush",
                    "peony", "sunflower", "pink_petals", "wildflowers", "lily_of_the_valley" -> 20;
            default -> 21;
        };
    }

    private static final String[] WOODS = {"oak_", "spruce_", "birch_", "jungle_", "acacia_",
            "dark_oak_", "pale_oak_", "cherry_", "mangrove_", "bamboo_", "crimson_", "warped_", "poplar_"};

    static TileStore.Sample sample(ChunkAccess chunk, String dimension) {
        var cp = chunk.getPos();
        var pos = new BlockPos.MutableBlockPos();
        int[] colors = new int[256];
        short[] heights = new short[256];
        byte[] materials = new byte[256];
        String[] states = new String[256];
        ColumnLayers.Layer[] below = null;
        Appearance[] surfaces = new Appearance[ColumnLayers.MAX_LAYERS];
        int[] shades = new int[surfaces.length], levels = new int[surfaces.length];
        int min = chunk.getMinY();
        boolean nether = dimension.equals("nether");
        Biome last = null;
        Palette palette = null;
        BlockState previous = null;
        Appearance appearance = null;
        for (int i=0; i<256; i++) {
            int x = cp.getMinBlockX() + i%16;
            int z = cp.getMinBlockZ() + i/16;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            if (nether) {
                // Skip contiguous roof material until reaching the first open space.
                y = Math.min(y, 120);
                while (y > min && !chunk.getBlockState(pos.set(x,y,z)).isAir()) y--;
            }
            int count=0, limit=ColumnLayers.MAX_DEPTH;
            BlockState plant=null;
            for (; y >= min && (count==0 || levels[0]-y<=limit); y--) {
                var state = chunk.getBlockState(pos.set(x,y,z));
                if (state.isAir()) continue;
                // A run of stalks or hanging vines covers the same footprint
                // repeatedly. Keep its crown and leave room for the real floor.
                if (plant!=null && state.getBlock()==plant.getBlock()) continue;
                MapColor map = state.getMapColor(chunk, pos);
                if (state != previous) {
                    previous=state;
                    appearance=APPEARANCES.computeIfAbsent(state,Terrain::describe);
                }
                if (map==MapColor.NONE && !appearance.partial) continue;
                if (count==0 && appearance.kind==1 && verticalPlant(appearance.key)) {
                    plant=state;
                    limit=ColumnLayers.PLANT_DEPTH;
                }
                // One water layer represents the whole column, down to a shallow bed.
                if (count>0 && appearance.kind==3 && surfaces[count-1].kind==3) continue;
                int rgb = map==MapColor.NONE ? 0xadc8cd : map.col;
                if (state.is(Blocks.POTTED_FERN) || appearance.kind==22 || map == MapColor.GRASS || map == MapColor.PLANT || map == MapColor.WATER) {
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
                        rgb = appearance.kind==22
                                ? biome.getSpecialEffects().dryFoliageColorOverride().orElse(palette.dry())
                                : vegetation(biome, palette, map == MapColor.GRASS ||
                                        state.is(Blocks.POTTED_FERN) || (appearance.kind==1 && !state.is(Blocks.VINE)), x, z);
                    }
                }
                // Species with fixed colors are independent of grass tint.
                var block = state.getBlock();
                if (block == Blocks.WATER_CAULDRON) rgb=chunk.getBiome(x,y,z).value().getWaterColor();
                else if (block == Blocks.DIRT_PATH) rgb = 0xb89a61;
                else if (block == Blocks.FARMLAND) rgb = 0x795032;
                else if (block == Blocks.WHEAT) rgb = 0xc8af46;
                else if (block == Blocks.LAVA) rgb = 0xff6616;
                else if (block == Blocks.SPRUCE_LEAVES) rgb = 0x619961;
                else if (block == Blocks.BIRCH_LEAVES) rgb = 0x80a755;
                else if (block == Blocks.CHERRY_LEAVES) rgb = 0xf4b5cd;
                else if (block == Blocks.PALE_OAK_LEAVES) rgb = 0x878d76;
                else if (block == Blocks.RED_POPLAR_LEAVES) rgb = 0xb24031;
                else if (block == Blocks.ORANGE_POPLAR_LEAVES) rgb = 0xd67832;
                else if (block == Blocks.YELLOW_POPLAR_LEAVES) rgb = 0xe7b842;
                surfaces[count]=appearance;
                shades[count]=0xff000000 | rgb;
                levels[count++]=y;
                if (!appearance.partial || count==surfaces.length) break;
            }
            if (count==0) continue;
            colors[i]=shades[0];
            heights[i]=(short)levels[0];
            materials[i]=surfaces[0].kind;
            states[i]=surfaces[0].key;
            if (count>1) {
                if (below==null) below=new ColumnLayers.Layer[256];
                for (int j=count-1;j>0;j--) {
                    Appearance a=surfaces[j];
                    if (a.key!=null) below[i]=new ColumnLayers.Layer(a.key,shades[j],a.kind,
                            levels[0]-levels[j],below[i],j==1 ? shades[0] : 0);
                }
            }
        }
        return new TileStore.Sample(dimension, cp.x(), cp.z(), colors, heights, materials, states,below);
    }

    // Approximate vanilla climate tints without loading client textures on a dedicated server.
    record Palette(int grass, int foliage, int dry) {
        Palette(int grass,int foliage) { this(grass,foliage,0xa36d46); }
    }
    static Palette palette(String name, float temperature, boolean rain) {
        return switch (name) {
            case "minecraft:plains", "minecraft:sunflower_plains", "minecraft:river", "minecraft:beach" ->
                    new Palette(0x91bd59,0x77ab2f,0xa37546);
            case "minecraft:forest", "minecraft:flower_forest", "minecraft:dark_forest", "minecraft:dappled_forest" ->
                    new Palette(0x79c05a,0x59ae30);
            case "minecraft:birch_forest", "minecraft:old_growth_birch_forest" -> new Palette(0x88bb67,0x6ba941,0xa37246);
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

    static int blend(int a, int b, int weight) {
        int c = 0;
        for (int n=0; n<24; n+=8)
            c |= ((((a>>n)&255)*(100-weight) + ((b>>n)&255)*weight)/100) << n;
        return c;
    }
}
