package com.lykcloud.lykmap;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Resource data stays on the server. After publication only the tile worker uses the caches. */
final class BlockTextures {
    private static final Pattern ASSET = Pattern.compile("(?:[^/]+/)?(assets/[a-z0-9_.-]+/(?:textures/block/[a-z0-9_./-]+\\.png|(?:blockstates|models/block)/[a-z0-9_./-]+\\.json))");
    private static final JsonObject EMPTY = new JsonObject();
    private static final String[] SIDES = {"up","north","down","south"};
    // Legacy tiles may lack exact IDs until a saved-chunk scan finishes.
    private static final String[] MATERIAL = {"","grass_block,snowy=false","oak_leaves","water","sand","dirt",
            "oak_planks","stone","cobblestone","bricks","oak_log,axis=y","snow_block","lava","wheat,age=7",
            "farmland,moisture=7","netherrack","ice","white_wool","terracotta","iron_block","poppy"};
    private final Map<String,byte[]> assets = new HashMap<>();
    private final Map<String,JsonObject> models = lru(384);
    private final Map<String,int[][]> images = lru(512);
    private final Map<String,List<Face>> states = lru(1024);
    final String version;

    private static <T> Map<String,T> lru(int limit) {
        return new LinkedHashMap<>(64,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String,T> eldest) { return size()>limit; }
        };
    }

    BlockTextures(byte[] zip) throws IOException {
        try {
            version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip));
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        int total=0, count=0;
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry=in.getNextEntry())!=null;) {
                if (++count>40_000) throw new IOException("Too many pack entries");
                String path=entry.getName();
                var match=ASSET.matcher(path);
                // Limit ignored entries too. ZipInputStream otherwise inflates them on getNextEntry.
                boolean relevant=path.length()<=512 && !path.contains("..") && match.matches();
                int cap=relevant && path.endsWith(".json") ? 128*1024 : 2*1024*1024;
                byte[] data=in.readNBytes(cap+1);
                if (data.length>cap || (total+=data.length)>24*1024*1024)
                    throw new IOException("Pack exceeds decoded resource limits");
                if (relevant && assets.put(match.group(1),data)!=null) throw new IOException("Duplicate block resource");
            }
        }
        if (assets.keySet().stream().filter(k->k.endsWith(".png")).noneMatch(k->image(k)!=null))
            throw new IOException("Missing readable block textures");
    }

    private static String path(String group,String id) {
        if (id==null || id.length()>256) return "";
        int colon=id.indexOf(':');
        String namespace=colon<0 ? "minecraft" : id.substring(0,colon);
        return "assets/"+namespace+"/"+group+"/"+id.substring(colon+1)+(group.equals("textures")?".png":".json");
    }

    private JsonObject json(String type,String id) {
        String name=path(type,id);
        return models.computeIfAbsent(name,k->{
            var raw=assets.get(k);
            if (raw!=null) try {
                return JsonParser.parseString(new String(raw,StandardCharsets.UTF_8)).getAsJsonObject();
            } catch(RuntimeException ignored) {}
            return EMPTY;
        });
    }

    private static JsonObject object(JsonObject obj,String key) {
        return obj.has(key) && obj.get(key).isJsonObject() ? obj.getAsJsonObject(key) : EMPTY;
    }
    private static String str(JsonObject obj,String key) {
        return obj.has(key) ? obj.get(key).getAsString() : "";
    }
    private static int number(JsonObject obj,String key,int fallback) {
        return obj.has(key) ? obj.get(key).getAsInt() : fallback;
    }
    private static int turns(JsonObject obj,String key) {
        return Math.floorMod(number(obj,key,0)/90,4);
    }

    // Use the first square of a vertical animation strip. Build alpha-weighted mip levels once.
    private int[][] image(String name) {
        if (images.containsKey(name)) return images.get(name);
        var bytes=assets.get(name);
        if (bytes==null) return null;
        int[][] levels=null;
        try (var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            ByteBuffer png=ByteBuffer.wrap(bytes);
            int width=png.getInt(16), height=png.getInt(20);
            if (png.getLong(0)!=0x89504e470d0a1a0aL || png.getInt(12)!=0x49484452 ||
                    width<1 || width>512 || height<width || height>8192 || width*height>2_097_152)
                throw new IOException("Invalid texture size");
            BufferedImage img;
            var reader=ImageIO.getImageReadersByFormatName("PNG").next();
            try { reader.setInput(input,true,true);img=reader.read(0); }
            finally { reader.dispose(); }
            if (img==null) throw new IOException("Invalid image");
            levels=scale(img.getRGB(0,0,width,width,null,0,width),width);
        } catch(IOException | RuntimeException e) { levels=null; }
        images.put(name,levels);
        return levels;
    }

    private static int[][] scale(int[] raw,int width) {
        int[][] levels=new int[5][];
        for (int level=4;level>=0;level--) {
            int q=1<<level;
            int[] next=levels[level]=new int[q*q];
            for (int y=0;y<q;y++) for(int x=0;x<q;x++) {
                int x0=x*width/q, y0=y*width/q;
                int x1=Math.max(x0+1,(x+1)*width/q), y1=Math.max(y0+1,(y+1)*width/q);
                long r=0,g=0,b=0,a=0;
                for(int v=y0;v<y1;v++) for(int u=x0;u<x1;u++) {
                    int c=raw[v*width+u],alpha=c>>>24;
                    a+=alpha;r+=((c>>16)&255)*alpha;g+=((c>>8)&255)*alpha;b+=(c&255)*alpha;
                }
                if(a>0) next[y*q+x]=((int)(a/((x1-x0)*(y1-y0)))<<24)
                        |((int)(r/a)<<16)|((int)(g/a)<<8)|(int)(b/a);
            }
            raw=next;width=q;
        }
        return levels;
    }

    record Face(int[][] levels,boolean tint,byte[] heights,int weight,int[][] vineSprite) {
        Face(int[][] levels,boolean tint,byte[] heights,int weight) {
            this(levels,tint,heights,weight,null);
        }
        int pixel(int q,int u,int v) {
            return levels[Integer.numberOfTrailingZeros(q)][v*q+u];
        }
        int height(int u,int v) { return heights==null ? 16 : heights[v*16+u]&255; }
    }

    Face face(String state,int material,int seed) {
        if (state==null) {
            if (material<=0 || material>=MATERIAL.length) return null;
            state="minecraft:"+MATERIAL[material];
        }
        var list=states.computeIfAbsent(state,k->{
            try { return resolve(k); } catch(RuntimeException invalid) { return List.of(); }
        });
        if (list.isEmpty()) return null;
        if (list.size()==1) return list.getFirst();
        int total=0;
        for (var face:list) total+=face.weight();
        int n=Integer.remainderUnsigned(seed,total);
        for (var face:list) if ((n-=face.weight())<0) return face;
        return null;
    }

    static boolean legacyCandle(String state) {
        if (state==null || !state.contains("candle") || state.contains(",candles=")) return false;
        int end=state.indexOf(',');
        String id=end<0?state:state.substring(0,end);
        return id.startsWith("minecraft:") && (id.equals("minecraft:candle") || id.endsWith("_candle"));
    }

    private List<Face> resolve(String state) {
        // A v0.6.0 survey lacks the count. Show one until the chunk is re-sampled.
        if (legacyCandle(state)) state+=",candles=1";
        String[] values=state.split(",");
        String id=values[0];
        var props=new HashMap<String,String>();
        for(int i=1;i<values.length;i++) {
            String[] kv=values[i].split("=",2);
            if(kv.length==2)props.put(kv[0],kv[1]);
        }
        // Old surveys recorded the facing but not the number of leaves or flowers.
        // Draw a sparse cluster while the exact state is queued for resampling.
        if (id.equals("minecraft:leaf_litter")) {
            props.putIfAbsent("segment_amount","1");
            props.putIfAbsent("facing","north");
        } else if (id.equals("minecraft:wildflowers") || id.equals("minecraft:pink_petals")) {
            props.putIfAbsent("flower_amount","1");
            props.putIfAbsent("facing","north");
        }
        var block=json("blockstates",id);
        JsonElement choice=null;
        for(var entry:object(block,"variants").entrySet()) {
            if(entry.getKey().isEmpty() || Arrays.asList(values).containsAll(Arrays.asList(entry.getKey().split(",")))) {
                choice=entry.getValue();break;
            }
        }
        var list=new ArrayList<Face>();
        if(choice==null && block.has("multipart")) {
            // Each matching rule contributes geometry. The post and rails are simultaneous.
            var parts=new ArrayList<JsonObject>();
            for(var e:block.getAsJsonArray("multipart")) {
                var part=e.getAsJsonObject();
                if(!matches(object(part,"when"),props,0))continue;
                JsonElement apply=part.get("apply");
                if(apply.isJsonArray())apply=apply.getAsJsonArray().get(0);
                parts.add(apply.getAsJsonObject());
                if(parts.size()==32)break;
            }
            if (parts.isEmpty() && id.endsWith("_wall")) {
                // A disconnected wall with up=false has no visible geometry.
                list.add(new Face(scale(new int[256],16),false,new byte[256],1));
            } else add(list,id,props,parts,1);
        } else {
            var choices=new JsonArray();
            if(choice!=null && choice.isJsonArray())choices=choice.getAsJsonArray();
            else choices.add(choice==null?EMPTY:choice);
            for(int i=0;i<Math.min(16,choices.size());i++) {
                var variant=choices.get(i).getAsJsonObject();
                add(list,id,props,List.of(variant),Math.clamp(number(variant,"weight",1),1,65535));
            }
        }
        return list;
    }

    private static boolean matches(JsonObject rule,Map<String,String> props,int depth) {
        if(depth>8)return false;
        for(var kv:rule.entrySet()) {
            String key=kv.getKey();
            if(key.equals("OR") || key.equals("AND")) {
                boolean or=key.equals("OR"),matched=!or;
                for(var item:kv.getValue().getAsJsonArray()) {
                    if(matches(item.getAsJsonObject(),props,depth+1)==or){matched=or;break;}
                }
                if(!matched)return false;
            } else {
                String value=kv.getValue().getAsString();
                boolean exclude=value.startsWith("!");
                if(Arrays.asList(value.substring(exclude?1:0).split("\\|")).contains(props.get(key))==exclude)return false;
            }
        }
        return true;
    }

    private static String dereference(Map<String,String> textures,String ref) {
        for(int i=0;i<12 && ref.startsWith("#");i++)ref=textures.getOrDefault(ref.substring(1),"");
        return ref;
    }

    private static boolean tinted(String name,boolean mask) {
        if(name.endsWith("/bamboo_stage0"))return false; // precolored sapling
        if(name.matches(".*/(?:cherry|pale_oak|red_poplar|orange_poplar|yellow_poplar|azalea|flowering_azalea)_leaves"))return false;
        return mask || name.endsWith("grass_block_top") || name.endsWith("_leaves") || name.endsWith("short_grass");
    }

    private void add(List<Face> list,String id,Map<String,String> props,List<JsonObject> parts,int weight) {
        var baked=new TopModel();
        for(var variant:parts) {
            var fallback=project(baked,id,props,variant,weight);
            if(fallback!=null && parts.size()==1 && !baked.drawn) {
                list.add(fallback);
                return;
            }
        }
        if(!baked.drawn)return;
        // Coordinate-seeded quarter turns break repeating crop patterns, even after a restart.
        int versions=baked.plant ? 4 : 1;
        for(int i=0;i<versions;i++) {
            if(i!=0)baked.rotateCrown();
            list.add(new Face(scale(baked.pixels,16),baked.tinted,baked.heights(),weight,baked.vineSprite));
        }
    }

    private Face project(TopModel baked,String id,Map<String,String> props,JsonObject variant,int weight) {
        String base=id.replace(":",":block/");
        var textures=new HashMap<String,String>();
        JsonArray elements=null;
        String key=variant.has("model")?str(variant,"model"):base;
        for(int depth=0;depth<12 && !key.isEmpty();depth++) {
            var item=json("models",key);
            if(elements==null && item.has("elements"))elements=item.getAsJsonArray("elements");
            for(var e:object(item,"textures").entrySet()) {
                var binding=e.getValue();
                // Modern packs may attach sprite options such as force_translucent.
                if(binding.isJsonObject())binding=binding.getAsJsonObject().get("sprite");
                if(binding!=null && binding.isJsonPrimitive()) textures.putIfAbsent(e.getKey(),binding.getAsString());
            }
            key=str(item,"parent");
        }
        int pitch=turns(variant,"x"),yaw=turns(variant,"y");
        boolean lock=variant.has("uvlock") && variant.get("uvlock").getAsBoolean();
        boolean plantTint=false;
        // Vanilla bamboo crowns are a second multipart model with two
        // perpendicular upright planes. Retain their sprite even when the
        // stalk has already painted its cap. Honor custom top geometry first.
        int[] bambooLeaves=null;
        boolean bamboo=id.equals("minecraft:bamboo") && pitch==0 && textures.containsKey("texture")
                && !"none".equals(props.getOrDefault("leaves","none"));
        // Vertical edge-only multipart faces share the same output. Project each
        // attachment even when a previous part already painted another side.
        boolean edge=pitch==0 && switch (id) {
            case "minecraft:vine", "minecraft:glow_lichen", "minecraft:resin_clump",
                 "minecraft:sculk_vein", "minecraft:pale_moss_carpet", "minecraft:fire" -> true;
            default -> false;
        };
        if(elements!=null)for(int i=0;i<Math.min(256,elements.size());i++) {
            var element=elements.get(i).getAsJsonObject();
            var faces=object(element,"faces");
            if (bamboo && (faces.has("up") || element.has("rotation"))) bamboo=false;
            for(var entry:faces.entrySet()) {
                var face=entry.getValue().getAsJsonObject();
                boolean tint=number(face,"tintindex",-1)>=0;
                plantTint|=tint;
                if (bamboo && entry.getKey().equals("north")) {
                    int[][] sprite=image(path("textures",dereference(textures,str(face,"texture"))));
                    if (sprite!=null) bambooLeaves=sprite[4];
                }
                boolean rim=edge && !element.has("rotation") && entry.getKey().equals("north");
                if(!rim && !element.has("rotation") && !entry.getKey().equals(SIDES[pitch]))continue;
                String ref=dereference(textures,str(face,"texture"));
                int[][] img=image(path("textures",ref));
                if(img==null)continue;
                if (rim) {
                    baked.edge(img[4],yaw,tinted(ref,tint));
                    // Reuse the pack's own sprite if an old survey has no floor.
                    if (id.equals("minecraft:vine")) baked.vineSprite=img;
                } else baked.paint(element,entry.getKey(),face,img[4],tinted(ref,tint),pitch,yaw,lock);
            }
        }
        if (bamboo && bambooLeaves!=null) baked.bambooCrown(bambooLeaves);
        if(baked.drawn)return null;
        boolean water=id.equals("minecraft:water") || id.equals("minecraft:bubble_column");
        boolean horizontal=Set.of("x","z").contains(props.getOrDefault("axis","y"));
        String fallback=water?"block/water_still":id.equals("minecraft:lava")?"block/lava_still":horizontal?base:base+"_top";
        var refs=new ArrayList<String>();
        boolean ladder=id.equals("minecraft:ladder");
        if (ladder && textures.containsKey("texture")) refs.add(dereference(textures,textures.get("texture")));
        for(String option:List.of("up","top","end","all","cross","crop","particle","side"))
            if(textures.containsKey(option))refs.add(dereference(textures,textures.get(option)));
        refs.add(fallback);refs.add(base);
        for(String ref:refs) {
            int[][] img=image(path("textures",ref));
            if(img==null)continue;
            if (ladder) {
                int side=switch (props.getOrDefault("facing","north")) {
                    case "east" -> 3;
                    case "south" -> 0;
                    case "west" -> 1;
                    default -> 2;
                };
                baked.edge(img[4],side,false);
                return null;
            }
            if (id.equals("minecraft:nether_portal")) {
                baked.portal(img[4],"x".equals(props.get("axis")));
                return null;
            }
            boolean crop=textures.containsKey("crop") || Terrain.material(id.substring(id.indexOf(':')+1))==13;
            boolean tint=tinted(ref,plantTint);
            if(crop || textures.containsKey("cross")) {
                int age=Integer.parseInt(props.getOrDefault("age","-1"));
                baked.plant(img[4],crop,tint,age,id.endsWith("beetroots") || id.endsWith("nether_wart")?3:7);
                return null;
            }
            return new Face(img,water || tint,null,weight);
        }
        return null;
    }
}
