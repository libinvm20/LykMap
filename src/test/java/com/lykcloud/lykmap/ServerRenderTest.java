package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ServerRenderTest {
    @TempDir Path folder;
    private static final DetailRenderer.Key TILE = new DetailRenderer.Key("overworld",16,0,0);

    private static void json(ZipOutputStream out, String path, String content) throws IOException {
        out.putNextEntry(new ZipEntry("assets/test/"+path+".json"));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    // An asymmetric synthetic texture makes every rotation observable without game files.
    private byte[] fixture(int blue) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var texture = new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<16;y++) for(int x=0;x<16;x++)
            texture.setRGB(x,y,0xff000000 | (x*16<<16) | (y*16<<8) | blue);
        try (var out = new ZipOutputStream(bytes)) {
            json(out,"blockstates/log","""
                    {"variants":{"axis=y":{"model":"test:block/log"},
                                 "axis=x":{"model":"test:block/log","x":90,"y":90}}}
                    """);
            json(out,"models/block/log","""
                    {"parent":"test:block/base","textures":{"end":"test:block/face","side":"#end"}}
                    """);
            json(out,"models/block/base","""
                    {"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                      "up":{"texture":"#end"},"north":{"texture":"#side"}}}]}
                    """);
            out.putNextEntry(new ZipEntry("assets/test/textures/block/face.png"));
            ImageIO.write(texture,"png",out);
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    @Test void settingsAndTextureSelection() throws Exception {
        var file=folder.resolve("lykmap.properties");
        assertEquals(16,Settings.load(file).render().pixelsPerBlock());
        for (var invalid:List.of("renderMode=invalid","texturePack=../bad.zip","texturePack=/tmp/x.zip",
                "pixelsPerBlock=3","maxTileCacheMB=-1","ambientOcclusion=maybe")) {
            Files.writeString(file,invalid);
            assertThrows(IllegalArgumentException.class,()->Settings.load(file),invalid);
        }
        Files.writeString(file,"renderMode=overview\n");
        assertEquals(1,Settings.load(file).render().pixelsPerBlock());
        var textures=new BlockTextures(fixture(77));
        var upright=textures.face("test:log,axis=y",10,0);
        var across=textures.face("test:log,axis=x",10,0);
        assertEquals(0xff20304d,upright.pixel(16,2,3));
        assertEquals(0xffc0204d,across.pixel(16,2,3));
        assertEquals(0xff08084d,upright.pixel(8,0,0));
        assertNull(textures.face("test:missing",10,0));
        assertEquals(new TileStore.Key("end",-1,-2),new DetailRenderer.Key("end",8,-1,-9).parent());
    }

    @Test void partialPacksOverrideOnlyTheirOwnFilesAndChangeTheCacheKey() throws Exception {
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)) {
            var img=new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
            for(int y=0;y<16;y++)for(int x=0;x<16;x++)img.setRGB(x,y,0xffcc2244);
            zip.putNextEntry(new ZipEntry("custom/assets/test/textures/block/face.png"));
            ImageIO.write(img,"png",zip);
            zip.closeEntry();
        }
        byte[] overlay=bytes.toByteArray();
        var layered=new BlockTextures(overlay,fixture(77));
        assertEquals(0xffcc2244,layered.face("test:log,axis=y",10,0).pixel(16,2,3));
        assertNotEquals(new BlockTextures(overlay).version,layered.version);
        assertNotEquals(new BlockTextures(fixture(77)).version,layered.version);
        assertNotEquals(new BlockTextures(overlay,fixture(99)).version,layered.version);
        assertThrows(IOException.class,()->new BlockTextures(new byte[4],fixture(77)));
    }

    private DefaultPack loadPack(int blue) throws Exception {
        Files.write(folder.resolve("test.zip"),fixture(blue));
        var pack=new DefaultPack(folder,"test.zip",false);
        for(int i=0;i<500 && pack.status().equals("loading");i++)Thread.sleep(10);
        assertEquals("ready",pack.status());
        return pack;
    }

    private static TileStore.Sample sample(int cx,int height,String axis) {
        var sample=new TileStore.Sample("overworld",cx,0,new int[256],new short[256],new byte[256],new String[256]);
        Arrays.fill(sample.colors(),0xff806040);
        Arrays.fill(sample.materials(),(byte)10);
        Arrays.fill(sample.heights(),(short)height);
        Arrays.fill(sample.states(),"test:log,axis="+axis);
        return sample;
    }

    private static byte[] request(TileStore store, DetailRenderer.Key tile) throws Exception {
        return store.detail(tile).get(5,TimeUnit.SECONDS);
    }

    private static int pixel(byte[] png,int x,int y) throws IOException {
        var image=ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(256,image.getWidth());
        assertEquals(256,image.getHeight());
        return image.getRGB(x,y);
    }

    @Test void sharedCacheSurvivesRestartAndTracksChanges() throws Exception {
        var pack=loadPack(77);
        var options=Settings.load(folder.resolve("lykmap.properties")).render();
        var path=folder.resolve("tiles");
        byte[] edge;
        try (var store=new TileStore(path)) {
            store.configure(pack,options);
            store.hold(true);
            assertTrue(store.offer(sample(0,80,"y")));
            assertNull(request(store,TILE));
            store.hold(false);
            byte[] first=request(store,TILE);
            assertEquals(0xff20304d,pixel(first,2,3));
            assertEquals(1,store.renders.get());
            store.hold(true);
            assertArrayEquals(first,request(store,TILE));
            store.hold(false);
            assertTrue(store.offer(sample(4,79,"y")));
            assertArrayEquals(first,request(store,TILE));
            assertEquals(1,store.renders.get(),"unrelated chunks should keep the cached tile");
            assertTrue(store.offer(sample(0,80,"x")));
            byte[] rotated=request(store,TILE);
            assertEquals(0xffc0204d,pixel(rotated,2,3));
            assertTrue(store.offer(sample(-1,83,"y")));
            edge=request(store,TILE);
            assertNotEquals(pixel(rotated,1,66),pixel(edge,1,66),"neighbor casts a shadow across X=0");
            assertEquals(pixel(rotated,145,66),pixel(edge,145,66));
            assertEquals(3,store.renders.get());
            for(int q:List.of(2,4,8))
                assertEquals(0,pixel(request(store,new DetailRenderer.Key("overworld",q,0,0)),255,255));
            assertEquals(0,request(store,new DetailRenderer.Key("overworld",16,1,1)).length);
            assertTrue(store.detailBytes()>0);
        }
        try (var store=new TileStore(path)) {
            store.configure(pack,options);
            assertArrayEquals(edge,request(store,TILE));
            assertEquals(1,store.hits.get());
            assertEquals(0,store.renders.get());
            store.configure(loadPack(88),options);
            assertEquals(88,pixel(request(store,TILE),145,66)&255);
            assertEquals(1,store.renders.get());
            var low=new Settings.Render("test.zip",8,false,0,true,true,true,true);
            store.configure(pack,low);
            assertEquals(0,request(store,TILE).length);
            assertEquals(0,request(store,new DetailRenderer.Key("overworld",4,0,0)).length);
            assertTrue(request(store,new DetailRenderer.Key("overworld",8,0,0)).length>0);
            assertEquals(0,store.detailBytes());
            assertEquals(0,store.errors.get());
        }
    }

    @Test void changingCacheBudgetKeepsBothBrowserVersionAndDiskHits() throws Exception {
        var pack=loadPack(77);
        try (var store=new TileStore(folder.resolve("tiles"))) {
            store.configure(pack,new Settings.Render("test.zip",16,true,2048,true,true,true,true));
            assertTrue(store.offer(sample(0,80,"y")));
            byte[] first=request(store,TILE);
            var initial=store.rendering();
            store.configure(pack,new Settings.Render("test.zip",16,true,1024,true,true,true,true));
            assertEquals(initial,store.rendering());
            assertArrayEquals(first,request(store,TILE));
            assertEquals(1,store.hits.get());
            assertEquals(1,store.renders.get());
            store.configure(pack,new Settings.Render("test.zip",16,true,1024,true,false,true,true));
            assertNotEquals(initial.version(),store.rendering().version());
            assertNotNull(request(store,TILE));
            assertEquals(2,store.renders.get(),"lighting changes invalidate the tile");
        }
    }

    private static void damage(Path file) throws IOException {
        var bytes=Files.readAllBytes(file);
        var png=java.nio.ByteBuffer.wrap(bytes);
        int at=8;
        while (png.getInt(at+4)!=0x49444154) at+=12+png.getInt(at);
        bytes[at+8]^=1; // Alter the compressed image while preserving length and signature.
        Files.write(file,bytes);
    }

    @Test void damagedPngRegeneratesEvenAfterRestart() throws Exception {
        var pack=loadPack(77);
        var options=Settings.load(folder.resolve("lykmap.properties")).render();
        Path root=folder.resolve("tiles"), file;
        byte[] first;
        try (var store=new TileStore(root)) {
            store.configure(pack,options);
            assertTrue(store.offer(sample(0,80,"y")));
            first=request(store,TILE);
            try (var files=Files.list(folder.resolve("rendered"))) {
                file=files.findFirst().orElseThrow();
            }
            damage(file);
            assertArrayEquals(first,request(store,TILE));
            assertEquals(2,store.renders.get());
            assertEquals(0,store.hits.get());
            assertEquals(first.length,store.detailBytes());
            assertArrayEquals(first,Files.readAllBytes(file));
        }
        damage(file);
        try (var store=new TileStore(root)) {
            store.configure(pack,options);
            assertArrayEquals(first,request(store,TILE));
            assertEquals(1,store.renders.get());
            assertArrayEquals(first,request(store,TILE));
            assertEquals(1,store.hits.get());
            assertEquals(0,store.errors.get());
            assertArrayEquals(first,Files.readAllBytes(file));
        }
    }

    @Test void httpServesOnlyFinishedTilesAndRevalidatesThem() throws Exception {
        var pack=loadPack(77);
        var options=Settings.load(folder.resolve("lykmap.properties")).render();
        var path=folder.resolve("tiles");
        try (var writer=new TileStore(path)) {
            assertTrue(writer.offer(sample(-1,80,"y")));
        }
        try (var store=new TileStore(path);
             var server=new MapHttp("127.0.0.1",0,path,MapTest.state("test"),MapHttp.Branding.read(folder,folder));
             var client=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            store.configure(pack,options);
            server.configure(store,true);
            var url=URI.create("http://127.0.0.1:"+server.port()+"/tiles/overworld/16/-1/0.png");
            var get=HttpRequest.newBuilder(url).build();
            var body=HttpResponse.BodyHandlers.ofByteArray();
            store.hold(true);
            var busy=client.send(get,body);
            assertEquals(202,busy.statusCode());
            assertTrue(busy.headers().firstValue("Retry-After").isPresent());
            store.hold(false);
            var tile=client.send(get,body);
            assertEquals(200,tile.statusCode());
            assertEquals("image/png",tile.headers().firstValue("Content-Type").orElseThrow());
            assertEquals(0xff20304d,pixel(tile.body(),2,3));
            String tag=tile.headers().firstValue("ETag").orElseThrow();
            var conditional=HttpRequest.newBuilder(url).header("If-None-Match",tag).build();
            store.hold(true);
            assertEquals(304,client.send(conditional,body).statusCode());
            store.hold(false);
            assertTrue(store.offer(sample(-1,80,"x")));
            var changed=client.send(conditional,body);
            assertEquals(200,changed.statusCode());
            assertNotEquals(tag,changed.headers().firstValue("ETag").orElseThrow());
            assertEquals(0xffc0204d,pixel(changed.body(),2,3));
        }
    }

    @Test void evictionOnlyRemovesGeneratedImages() throws Exception {
        var cache=new DetailCache(folder);
        String a="a".repeat(64)+".png",b="b".repeat(64)+".png";
        Path unrelated=Files.writeString(folder.resolve("logo.png"),"unrelated");
        cache.limit(100);
        cache.write(a,new byte[80]);
        cache.write(b,new byte[40]);
        assertFalse(Files.exists(folder.resolve(a)));
        assertEquals(40,cache.bytes());
        cache.limit(0);
        assertEquals(0,cache.bytes());
        assertFalse(Files.exists(folder.resolve(b)));
        assertEquals("unrelated",Files.readString(unrelated));
    }
}
