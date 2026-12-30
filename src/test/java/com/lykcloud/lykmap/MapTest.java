package com.lykcloud.lykmap;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import javax.imageio.ImageIO;

/** Runs with ./gradlew check, without a dedicated server or test world. */
public final class MapTest {
    private static int assertions;
    private static void check(boolean condition,String description) {
        assertions++;
        if (!condition) throw new AssertionError(description);
    }
    private static TileStore.Sample sample(int cx,int cz,int color) {
        int[] rgb = new int[256];
        Arrays.fill(rgb,color);
        return new TileStore.Sample("overworld",cx,cz,rgb,new short[256],new byte[256],new String[256]);
    }
    private static void config(Path root) throws Exception {
        var file=root.resolve("map.properties");
        var defaults=Settings.load(file);
        check(defaults.port()==8100 && defaults.bind().equals("127.0.0.1"),"local defaults");
        check(defaults.autoResourcePack() && defaults.upgradeTiles(),"automatic textures by default");
        Files.writeString(file,"title=An older server\n");
        check(Settings.load(file).autoResourcePack() && Settings.load(file).upgradeTiles(),"upgrade existing configuration");
        Files.writeString(file,"autoResourcePack=false\nupgradeTiles=false\n");
        check(!Settings.load(file).autoResourcePack() && !Settings.load(file).upgradeTiles(),"disable automatic features");
        check(defaults.markers().isEmpty() && defaults.autoStart(),"no fake markers");
        check(defaults.health() && defaults.armor() && defaults.heldItem(),"player stats defaults");
        Files.writeString(file,"showHealth=false\nshowArmor=false\nshowHeldItem=false\npublicUrl=https://map.example.com/?key=ignored#anchor\n");
        var privateMap=Settings.load(file);
        check(privateMap.shareUrl().equals("https://map.example.com/"),"omit URL parameters");
        check(!privateMap.health() && !privateMap.armor() && !privateMap.heldItem(),"privacy switches");
        Files.writeString(file,"marker.shop=nether,-10,2,Shop, east\nshowSkins=false\n");
        var custom=Settings.load(file);
        check(custom.markers().getFirst().x()==-10 && !custom.skins(),"custom settings");
        check(custom.markers().getFirst().name().equals("Shop, east"),"marker name");
        for (String invalid : List.of("port=0","marker.err=other,1,2,no","showPlayers=fales","showArmor=yes","chunksPerTick=100")) {
            Files.writeString(file,invalid);
            try { Settings.load(file); throw new AssertionError("Accepted " + invalid); }
            catch (IllegalArgumentException expected) { assertions++; }
        }
        check(LykMap.shouldThrottle(false,45_000_000L,45),"pause");
        check(LykMap.shouldThrottle(true,41_000_000L,45),"hysteresis");
        check(!LykMap.shouldThrottle(true,39_999_999L,45),"resume");
        String hash="a".repeat(64);
        for(String host:List.of("textures.minecraft.net","untrusted.invalid")) {
            var json="{\"textures\":{\"SKIN\":{\"url\":\"http://"+host+"/texture/"+hash+"\"}}}";
            var encoded=Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
            check(Objects.equals(LykMap.texture(encoded),host.equals("textures.minecraft.net")?hash:null),"skin host");
        }
        check(LykMap.texture("bad!") == null,"malformed skin");
    }
    private static void cache(Path root) throws Exception {
        var a=sample(-1,-1,0xff996611);
        var b=sample(-16,-16,0xff3344ff);
        check(a.tile().id().equals("overworld/-1/-1")&&a.tile().equals(b.tile()),"negative floor division");
        check(sample(-17,16,0).tile().id().equals("overworld/-2/1"),"adjacent tiles");
        TileStore first=new TileStore(root);
        try(first) {
            check(first.offer(a)&&first.offer(b),"accept snapshots");
        }
        var changes=first.changes();
        check(changes.revision()==1&&changes.tiles().equals(List.of("overworld/-1/-1")),"coalesced changes");
        check(first.changes().tiles().isEmpty(),"drain once");
        var image=ImageIO.read(a.tile().path(root).toFile());
        check(image.getRGB(255,255)==TileStore.shade(a,255),"negative bottom right");
        check(image.getRGB(0,0)==TileStore.shade(b,0),"negative top left");
        check(image.getRGB(16,16)==0,"unknown pixels transparent");
        var inspected=new TileStore(root);
        try(inspected) {
            inspected.inspect(a.tile(),255);
            inspected.inspect(a.tile(),0);
        }
        var request=inspected.nextUpgrade();
        check(Arrays.equals(request.chunks(),new int[]{255,0}) && inspected.nextUpgrade()==null,
                "prioritize focus, deduplicate and skip unmapped chunks");
        TileStore again=new TileStore(root);
        try(again) {again.offer(a);}
        check(again.writes.get()==0,"identical chunk does not rewrite");
        try(var worker=new TileStore(root)) {
            worker.offer(sample(-1,-1,0));
            for(int n=0;n<36;n++) worker.offer(sample(16*n,0,0xff224455));
        }
        image=ImageIO.read(a.tile().path(root).toFile());
        check(image.getRGB(255,255)==0&&image.getRGB(0,0)==TileStore.shade(b,0),"preserve neighbor after eviction and restart");
    }

    private static void surfaces(Path root) throws Exception {
        check(Terrain.material("grass_block")==1 && Terrain.material("oak_leaves")==2,"grass vs tree");
        check(Terrain.material("water")==3 && Terrain.material("dirt_path")==5,"water vs path");
        check(Terrain.material("dark_oak_stairs")==6 && Terrain.material("cobblestone")==8,
                "timber vs cobbles");
        check(Terrain.material("stone_bricks")==9 && Terrain.material("spruce_log")==10,"brick vs log");
        check(Terrain.material("unknown_block")==21,"unrecognized material");
        var original=sample(-1,-1,0xff997755);
        var neighbor=sample(-2,-1,0xff339955);
        var target=original.tile().path(root);
        // A pre-0.3 PNG has no lyMD chunk. Its uncovered pixels must survive an upgrade.
        Files.createDirectories(target.getParent());
        var legacy=new java.awt.image.BufferedImage(256,256,java.awt.image.BufferedImage.TYPE_INT_ARGB);
        legacy.setRGB(8,32,0xff881166);
        ImageIO.write(legacy,"png",target.toFile());
        check(new SurfaceTile(target).data[32*256+8]==0,"legacy fallback");
        Arrays.fill(original.heights(),(short)-49);
        Arrays.fill(original.materials(),(byte)2);
        Arrays.fill(neighbor.heights(),(short)319);
        Arrays.fill(neighbor.materials(),(byte)6);
        try(var store=new TileStore(root)) {store.offer(original);store.offer(neighbor);}
        int end=65535, n=SurfaceTile.N;
        var first=new SurfaceTile(target);
        check(first.image.getRGB(8,32)==0xff881166,"preserve legacy pixels");
        check(first.data[end]==2 && first.data[end+n]==-49 && first.data[end+2*n]==-1,"negative height");
        check(first.data[end-16]==6 && first.data[end-16+n]==63 && first.data[end-16+2*n]==1,"high surface");
        check(Files.size(target)<8192,"compress sparse data");
        check(ImageIO.read(target.toFile()).getRGB(255,255)==TileStore.shade(original,255),"ordinary PNG reader");
        // A change can be invisible at overview resolution.
        original.materials()[255]=8;
        var second=new TileStore(root);
        try(second){second.offer(original);}
        check(second.writes.get()==1 && new SurfaceTile(target).data[end]==8,"material-only update");
        Arrays.fill(original.heights(),(short)77);
        var third=new TileStore(root);
        try(third){third.offer(original);}
        var saved=new SurfaceTile(target);
        check(third.writes.get()==1 && saved.data[end+n]==77 && saved.data[end-16]==6,"height-only update");
        var last=new TileStore(root);
        try(last){last.offer(original);}
        check(last.writes.get()==0,"no rewrite on identical detail");
        check(saved.states[end]==null,"v0.3 material tile without palette");
        check(Arrays.equals(saved.missing(255),new int[]{255,254,32}),"mapped chunks only");
        var complete=new SurfaceTile(root.resolve("surveyed.png"));
        complete.set(233,58,0xff771155,(byte)6,(short)33,"minecraft:oak_planks");
        check(complete.missing(62).length==0,"no scanning for fully identified tiles");
        complete.set(234,58,0xff771155,(byte)6,(short)33,null);
        check(Arrays.equals(complete.missing(62),new int[]{62}),"one mixed legacy column triggers repair");
        Arrays.fill(neighbor.states(),"minecraft:oak_planks");
        Arrays.fill(original.states(),"minecraft:oak_log,axis=y");
        try(var store=new TileStore(root)){store.offer(original);store.offer(neighbor);}
        var vertical=new SurfaceTile(target);
        check("minecraft:oak_log,axis=y".equals(vertical.states[end]),"state palette round trip");
        check(vertical.states[32*256+8]==null,"legacy columns remain unclassified");
        original.states()[255]="minecraft:oak_log,axis=x";
        var rotated=new TileStore(root);
        try(rotated){rotated.offer(original);}
        var horizontal=new SurfaceTile(target);
        check(rotated.writes.get()==1 && horizontal.image.getRGB(255,255)==vertical.image.getRGB(255,255)
                && "minecraft:oak_log,axis=x".equals(horizontal.states[end]),"orientation-only update");
        check("minecraft:oak_planks".equals(horizontal.states[end-16]),"preserve neighbor state");
        var duplicate=new TileStore(root);
        try(duplicate){duplicate.offer(original);}
        check(duplicate.writes.get()==0,"skip unchanged block states");
        for(int i=0;i<300;i++)
            horizontal.set(i%256,i/256,0xff000000,(byte)7,(short)0,"test:block_"+i);
        horizontal.save(target);
        var many=new SurfaceTile(target);
        check("test:block_299".equals(many.states[299]) && horizontal.states[end].equals(many.states[end]),
                "two-byte indices");
        byte[] bytes=Files.readAllBytes(target);
        int offset=45+java.nio.ByteBuffer.wrap(bytes).getInt(33);
        check(java.nio.ByteBuffer.wrap(bytes).getInt(offset+4)==SurfaceTile.BLOCKS,"palette after material data");
        bytes[offset+10]^=1;
        Files.write(target,bytes);
        try { new SurfaceTile(target); throw new AssertionError("accepted damaged palette"); }
        catch(IOException expected){assertions++;}
        bytes[offset+10]^=1;
        bytes[48]^=1;
        Files.write(target,bytes);
        try { new SurfaceTile(target); throw new AssertionError("accepted damaged surface"); }
        catch(IOException expected){assertions++;}
    }

    static MapHttp.State state(String title) {
        return new MapHttp.State(title,"live",List.of(new MapHttp.Player("Tester","overworld",-23,72,18,null,18.5f,20f,15,"Iron Sword")),
                List.of(new Settings.Marker("World spawn","overworld",0,0,true)),new TileStore.Changes(0,List.of()),
                6000L,"rain",Map.of("overworld",new MapHttp.Border(-50,-50,50,50)),"",0);
    }

    @org.junit.jupiter.api.Test
    void mapPipeline() throws Exception {
        Path root=Files.createTempDirectory("lykmap-test");
        try {
            config(root);
            try {DefaultPack.verified(new ByteArrayInputStream(new byte[5_805_588]));throw new AssertionError("accepted untrusted ZIP");}
            catch(IOException expected){assertions++;}
            var mockZip=new ByteArrayOutputStream();
            try(var zip=new java.util.zip.ZipOutputStream(mockZip)){
                for(String entry:List.of("assets/minecraft/textures/block/stone.png","assets/minecraft/sounds/random.ogg",
                        "assets/minecraft/blockstates/stone.json","private.txt","assets/minecraft/models/block/stone.json")){
                    zip.putNextEntry(new java.util.zip.ZipEntry(entry));
                    zip.write(42);zip.closeEntry();
                }
            }
            var members=new ArrayList<String>();
            try(var in=new java.util.zip.ZipInputStream(new ByteArrayInputStream(DefaultPack.blocks(mockZip.toByteArray())))){
                for(java.util.zip.ZipEntry e;(e=in.getNextEntry())!=null;)members.add(e.getName());
            }
            check(members.equals(List.of("assets/minecraft/textures/block/stone.png",
                    "assets/minecraft/blockstates/stone.json","assets/minecraft/models/block/stone.json")),"only block resources served");
            cache(root);
            surfaces(root.resolve("detail"));
            check(RadiusRender.intersects(0,0,16,1,0),"tangent chunk");
            check(!RadiusRender.intersects(0,0,16,1,1),"outside circle");
            check(RadiusRender.intersects(-1,-1,1,0,-1),"negative edge");
            check(!RadiusRender.intersects(-1,-1,1,0,0),"negative corner");
            check(Terrain.palette("minecraft:jungle",0.8f,true).grass() !=
                    Terrain.palette("minecraft:plains",0.8f,true).grass(),"biome grass colors");
            check(Terrain.palette("minecraft:savanna",0.8f,false).foliage() !=
                    Terrain.palette("minecraft:taiga",0.8f,true).foliage(),"biome leaf colors");
            Path branding=Files.createDirectory(root.resolve("branding"));
            var fallback=MapHttp.Branding.read(branding,root);
            try (var server=new MapHttp("127.0.0.1",0,root,state("Campfire"),fallback);
                 var client=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(4)).build()) {
                String base="http://127.0.0.1:"+server.port();
                for(String path:List.of("/","/style.css","/logo.svg","/logo","/favicon","/app.js","/pack.js","/detail.js","/api/state","/tiles/overworld/-1/-1.png")) {
                    var res=client.send(HttpRequest.newBuilder(URI.create(base+path)).build(),HttpResponse.BodyHandlers.ofByteArray());
                    check(res.statusCode()==200 && res.body().length>0,path);
                    if(path.endsWith(".png")) check(ImageIO.read(new ByteArrayInputStream(res.body())).getWidth()==256,"PNG format");
                }
                var binary=client.send(HttpRequest.newBuilder(URI.create(base+"/tiles/overworld/-1/-1.tile?focus=255")).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                check(binary.headers().firstValue("Content-Type").orElse("").equals("application/octet-stream")
                        && binary.headers().firstValue("Cache-Control").orElse("").contains("no-transform")
                        && Arrays.equals(binary.body(),Files.readAllBytes(sample(-1,-1,0).tile().path(root))),
                        "binary transport preserves PNG bytes");
                var disabled=client.send(HttpRequest.newBuilder(URI.create(base+DefaultPack.ROUTE)).build(),
                        HttpResponse.BodyHandlers.discarding());
                check(disabled.statusCode()==204,"disabled pack is unavailable");
                var json=client.send(HttpRequest.newBuilder(URI.create(base+"/api/state")).build(),HttpResponse.BodyHandlers.ofString()).body();
                for (var field:List.of("\"health\":18.5","\"armor\":15","\"heldItem\":\"Iron Sword\"",
                        "\"dayTime\":6000","\"weather\":\"rain\"","\"minX\":-50"))
                    check(json.contains(field),field);
                Path tile=sample(-1,-1,0).tile().path(root);
                Files.copy(tile,root.resolve("server-icon.png"));
                var inherited=MapHttp.Branding.read(branding,root);
                check(inherited.revision()!=fallback.revision(),"server icon fallback");
                Files.copy(sample(0,0,0).tile().path(root),branding.resolve("logo.png"));
                Files.copy(tile,branding.resolve("favicon.png"));
                server.rebrand(MapHttp.Branding.read(branding,root));
                for (String endpoint:List.of("logo","favicon")) {
                    var res=client.send(HttpRequest.newBuilder(URI.create(base+"/"+endpoint+"?v=1")).build(),HttpResponse.BodyHandlers.ofByteArray());
                    check(Arrays.equals(res.body(),Files.readAllBytes(branding.resolve(endpoint+".png"))),"custom "+endpoint);
                }
                for(String path:List.of("/nope","/tiles/overworld/0/0.txt","/tiles/other/0/0.png","/tiles/%2E%2E/0/0.png","/map.properties")) {
                    var res=client.send(HttpRequest.newBuilder(URI.create(base+path)).build(),HttpResponse.BodyHandlers.discarding());
                    check(res.statusCode()==404,path);
                }
                var missing=client.send(HttpRequest.newBuilder(URI.create(base+"/tiles/end/0/0.png")).build(),HttpResponse.BodyHandlers.discarding());
                check(missing.statusCode()==204,"unexplored area");
                var post=client.send(HttpRequest.newBuilder(URI.create(base+"/")).POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.discarding());
                check(post.statusCode()==405,"read only");
                var event=client.send(HttpRequest.newBuilder(URI.create(base+"/events")).build(),HttpResponse.BodyHandlers.ofInputStream());
                try(var reader=new BufferedReader(new InputStreamReader(event.body(),StandardCharsets.UTF_8))) {
                    check(reader.readLine().contains("Campfire")&&reader.readLine().isEmpty(),"SSE initial");
                    server.publish(state("Updated"));
                    check(reader.readLine().contains("Updated"),"SSE new state");
                }
            }
        } finally {
            try (var paths=Files.walk(root)) {
                for (Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("LykMap checks passed: " + assertions);
    }
}
