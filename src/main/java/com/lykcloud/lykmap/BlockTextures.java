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
    private final Map<String,List<Face>> states = lru(2048);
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
            levels=new int[5][];
            int[] raw=img.getRGB(0,0,width,width,null,0,width);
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
        } catch(IOException | RuntimeException e) { levels=null; }
        images.put(name,levels);
        return levels;
    }

    record Face(int[][] levels, boolean tint, int rotation, int weight) {
        int pixel(int q,int u,int v) {
            int i=switch(rotation) {
                case 1 -> (q-1-u)*q+v;
                case 2 -> q*q-1-(v*q+u);
                case 3 -> u*q+q-1-v;
                default -> v*q+u;
            };
            return levels[Integer.numberOfTrailingZeros(q)][i];
        }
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

    private List<Face> resolve(String state) {
        String[] values=state.split(",");
        String id=values[0];
        var props=new HashMap<String,String>();
        for(int i=1;i<values.length;i++) {
            String[] kv=values[i].split("=",2);
            if(kv.length==2)props.put(kv[0],kv[1]);
        }
        var block=json("blockstates",id);
        JsonElement choice=null;
        for(var entry:object(block,"variants").entrySet()) {
            if(entry.getKey().isEmpty() || Arrays.asList(values).containsAll(Arrays.asList(entry.getKey().split(",")))) {
                choice=entry.getValue();break;
            }
        }
        if(choice==null && block.has("multipart")) {
            for(var e:block.getAsJsonArray("multipart")) {
                var part=e.getAsJsonObject();
                if(object(part,"when").entrySet().stream().allMatch(kv->kv.getValue().isJsonPrimitive()
                        && Arrays.asList(kv.getValue().getAsString().split("\\|")).contains(props.get(kv.getKey())))) {
                    choice=part.get("apply");break;
                }
            }
        }
        var variants=new JsonArray();
        if(choice!=null && choice.isJsonArray()) variants=choice.getAsJsonArray();
        else variants.add(choice==null?EMPTY:choice);
        var list=new ArrayList<Face>();
        for(int i=0;i<Math.min(16,variants.size());i++) {
            var face=resolveFace(id,props.get("axis"),variants.get(i).getAsJsonObject());
            if(face!=null)list.add(face);
        }
        return list;
    }

    private Face resolveFace(String id,String axis,JsonObject variant) {
        String base=id.replace(":",":block/");
        var textures=new HashMap<String,String>();
        JsonArray elements=null;
        String key=variant.has("model")?str(variant,"model"):base;
        // Inherited faces use the most specific child's texture bindings.
        for(int depth=0;depth<12 && !key.isEmpty();depth++) {
            var item=json("models",key);
            if(elements==null && item.has("elements"))elements=item.getAsJsonArray("elements");
            for(var e:object(item,"textures").entrySet())
                if(e.getValue().isJsonPrimitive()) textures.putIfAbsent(e.getKey(),e.getValue().getAsString());
            key=str(item,"parent");
        }
        int pitch=turns(variant,"x");
        JsonObject best=EMPTY;
        boolean plant=false;
        double score=-Double.MAX_VALUE;
        if(elements!=null) for(var element:elements) {
            var part=element.getAsJsonObject();
            var faces=object(part,"faces");
            plant|=number(object(faces,"north"),"tintindex",-1)>=0;
            if(!faces.has(SIDES[pitch]))continue;
            var a=part.getAsJsonArray("from");var b=part.getAsJsonArray("to");
            int h=(pitch&1)==0?1:2;
            double top=pitch==1||pitch==2 ? 16-a.get(h).getAsDouble() : b.get(h).getAsDouble();
            double area=(b.get(0).getAsDouble()-a.get(0).getAsDouble())
                    *(b.get(3-h).getAsDouble()-a.get(3-h).getAsDouble());
            if(top*512+area>score) {best=object(faces,SIDES[pitch]);score=top*512+area;}
        }
        String ref=str(best,"texture");
        for(String fallback:List.of("up","top","end","all","cross","crop","particle","side"))
            if(ref.isEmpty())ref=textures.getOrDefault(fallback,"");
        for(int i=0;i<12 && ref.startsWith("#");i++)ref=textures.getOrDefault(ref.substring(1),"");
        boolean water=id.equals("minecraft:water")||id.equals("minecraft:bubble_column");
        boolean horizontal="x".equals(axis)||"z".equals(axis);
        String fallback=water?"block/water_still":id.equals("minecraft:lava")?"block/lava_still":horizontal?base:base+"_top";
        for(String option:List.of(ref,fallback,base)) {
            String name=path("textures",option);
            var img=image(name);
            if(img==null)continue;
            boolean painted=name.matches(".*/(?:cherry|pale_oak|red_poplar|orange_poplar|yellow_poplar|azalea|flowering_azalea)_leaves\\.png");
            boolean tint=!painted && (water || number(best,"tintindex",-1)>=0 || (best==EMPTY && plant)
                    || name.endsWith("grass_block_top.png") || name.endsWith("_leaves.png") || name.endsWith("short_grass.png"));
            int yaw=variant.has("y")?turns(variant,"y"):"x".equals(axis)?1:0;
            if(variant.has("uvlock") && variant.get("uvlock").getAsBoolean()) yaw=0;
            int rotation=(turns(best,"rotation")+yaw+(pitch==1?2:0))&3;
            return new Face(img,tint,rotation,Math.clamp(number(variant,"weight",1),1,65535));
        }
        return null;
    }
}
