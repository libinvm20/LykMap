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
        return new TileStore.Sample("overworld",cx,cz,rgb,new short[256]);
    }
    private static void config(Path root) throws Exception {
        var file=root.resolve("map.properties");
        var defaults=Settings.load(file);
        check(defaults.port()==8100 && defaults.bind().equals("127.0.0.1"),"local defaults");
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
            cache(root);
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
                for(String path:List.of("/","/style.css","/logo.svg","/logo","/favicon","/app.js","/api/state","/tiles/overworld/-1/-1.png")) {
                    var res=client.send(HttpRequest.newBuilder(URI.create(base+path)).build(),HttpResponse.BodyHandlers.ofByteArray());
                    check(res.statusCode()==200 && res.body().length>0,path);
                    if(path.endsWith(".png")) check(ImageIO.read(new ByteArrayInputStream(res.body())).getWidth()==256,"PNG format");
                }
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
