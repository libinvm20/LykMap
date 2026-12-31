package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ModelRenderTest {
    @TempDir Path root;

    private static void json(ZipOutputStream out,String file,String value) throws IOException {
        String path=file.contains(":") ? file.replace(':','/') : "test/"+file;
        out.putNextEntry(new ZipEntry("assets/"+path+".json"));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static BlockTextures pack() throws Exception {
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)) {
            json(zip,"models/block/light","""
                {"textures":{"lamp":{"sprite":"test:block/sample"}},"elements":[
                  {"from":[5,0,5],"to":[11,7,11],"faces":{"up":{"texture":"#lamp","uv":[0,9,6,15]}}},
                  {"from":[6,7,6],"to":[10,9,10],"faces":{"up":{"texture":"#lamp","uv":[1,1,5,5]}}}
                ]}
                """);
            json(zip,"blockstates/fence","""
                {"multipart":[{"apply":{"model":"test:block/post"}},
                  {"when":{"north":"true"},"apply":{"model":"test:block/rail"}},
                  {"when":{"east":"true"},"apply":{"model":"test:block/rail","y":90,"uvlock":true}},
                  {"when":{"south":"true"},"apply":{"model":"test:block/rail","y":180}},
                  {"when":{"west":"true"},"apply":{"model":"test:block/rail","y":270}}]}
                """);
            json(zip,"models/block/post","""
                {"elements":[{"from":[6,0,6],"to":[10,16,10],"faces":{"up":{"texture":"test:block/sample"}}}]}
                """);
            json(zip,"minecraft:models/block/sugar_cane","""
                {"textures":{"cross":"test:block/crown","particle":"test:block/sample"},"elements":[
                  {"from":[0,0,8],"to":[16,16,8],"faces":{"north":{"texture":"#cross","tintindex":0}}}]}
                """);
            json(zip,"minecraft:models/block/potted_fern","""
                {"textures":{"plant":"test:block/crown"},"elements":[
                  {"from":[5,0,5],"to":[11,6,11],"faces":{"up":{"texture":"test:block/sample"}}},
                  {"from":[2,4,8],"to":[14,16,8],"faces":{"north":{"texture":"#plant","tintindex":0}}}]}
                """);
            json(zip,"minecraft:blockstates/bamboo","""
                {"multipart":[{"apply":{"model":"test:block/post"}},
                  {"when":{"leaves":"large|small"},"apply":{"model":"test:block/crown"}}]}
                """);
            json(zip,"minecraft:blockstates/vine","""
                {"multipart":[{"when":{"north":"true"},"apply":{"model":"test:block/crown"}}]}
                """);
            json(zip,"models/block/crown","""
                {"textures":{"texture":"test:block/crown"},"elements":[
                  {"from":[0,0,8],"to":[16,16,8],"faces":{"north":{"texture":"#texture","tintindex":0}}}]}
                """);
            json(zip,"models/block/rail","""
                {"elements":[{"from":[7,11,0],"to":[9,14,9],"faces":{"up":{"texture":"test:block/sample"}}}]}
                """);
            json(zip,"models/block/wheat","""
                {"textures":{"crop":"test:block/sample"},"elements":[
                  {"from":[0,-1,4],"to":[16,15,4],"faces":{"north":{"texture":"#crop"}}}]}
                """);
            json(zip,"minecraft:blockstates/ladder","""
                {"variants":{"facing=north":{"model":"test:block/ladder"},
                  "facing=east":{"model":"test:block/ladder","y":90},
                  "facing=south":{"model":"test:block/ladder","y":180},
                  "facing=west":{"model":"test:block/ladder","y":270}}}
                """);
            json(zip,"models/block/ladder","""
                {"textures":{"texture":"test:block/sample"},"elements":[
                  {"from":[0,0,15.2],"to":[16,16,15.2],"faces":{"north":{"texture":"#texture"}}}]}
                """);
            json(zip,"minecraft:blockstates/candle","""
                {"variants":{"candles=1,lit=false":{"model":"test:block/post"},
                  "candles=4,lit=false":{"model":"test:block/light"}}}
                """);
            json(zip,"minecraft:blockstates/leaf_litter","""
                {"multipart":[
                  {"when":{"segment_amount":"1","facing":"north"},"apply":{"model":"test:block/scatter"}},
                  {"when":{"segment_amount":"1","facing":"east"},"apply":{"model":"test:block/scatter","y":90}},
                  {"when":{"segment_amount":"2|3|4"},"apply":{"model":"test:block/scatter"}},
                  {"when":{"segment_amount":"2|3|4"},"apply":{"model":"test:block/scatter","y":180}}
                ]}
                """);
            json(zip,"models/block/scatter","""
                {"elements":[{"from":[0,0.25,0],"to":[8,0.25,8],
                  "faces":{"up":{"texture":"test:block/scatter","tintindex":0}}}]}
                """);
            json(zip,"models/block/euler","""
                {"elements":[{"from":[0,0,0],"to":[4,2,8],
                  "rotation":{"origin":[8,0,8],"x":0,"y":90,"z":0},
                  "faces":{"up":{"texture":"test:block/sample"}}}]}
                """);
            var img=new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
            img.setRGB(2,1,0xff808080);
            img.setRGB(3,1,0xffc0c0c0);
            zip.putNextEntry(new ZipEntry("assets/test/textures/block/scatter.png"));
            ImageIO.write(img,"png",zip);
            zip.closeEntry();
            img.setRGB(7,7,0xff557722);
            zip.putNextEntry(new ZipEntry("assets/test/textures/block/crown.png"));
            ImageIO.write(img,"png",zip);
            zip.closeEntry();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)img.setRGB(x,z,0xff000033|(x<<16)|(z<<8));
            zip.putNextEntry(new ZipEntry("assets/test/textures/block/sample.png"));
            ImageIO.write(img,"png",zip);
            zip.closeEntry();
            var atlas=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
            for(int y=0;y<64;y++)for(int x=0;x<64;x++)atlas.setRGB(x,y,0xff0000ee|(x<<16)|(y<<8));
            for(String part:List.of("normal","normal_left","normal_right","ender","trapped","copper_oxidized")) {
                zip.putNextEntry(new ZipEntry("assets/minecraft/textures/entity/chest/"+part+".png"));
                ImageIO.write(atlas,"png",zip);
                zip.closeEntry();
            }
        }
        return new BlockTextures(bytes.toByteArray());
    }

    private static long count(BlockTextures.Face face) {
        return Arrays.stream(face.levels()[4]).filter(c->c>>>24!=0).count();
    }

    @Test void litterUsesCountRotationDryTintAndUnderlyingGrass() throws Exception {
        var textures=pack();
        var old="minecraft:leaf_litter,facing=north";
        var one=old+",segment_amount=1";
        var two=old+",segment_amount=2";
        assertEquals(2,count(textures.face(old,21,0)));
        assertEquals(2,count(textures.face(one,22,0)));
        assertEquals(4,count(textures.face(two,22,0)));
        var east=textures.face("minecraft:leaf_litter,segment_amount=1,facing=east",22,0);
        assertEquals(0xff808080,east.pixel(16,14,2));
        assertEquals(0,east.pixel(16,2,1));
        assertEquals(22,Terrain.material("leaf_litter"));
        var tile=new SurfaceTile(root.resolve("forest.png"));
        tile.set(0,0,0xffa36d46,(byte)22,(short)78,one);
        tile.layers.set(0,new ColumnLayers.Layer("test:floor",0xff487e33,1,1,null));
        var image=ImageIO.read(new ByteArrayInputStream(render(tile,textures).png()));
        assertEquals(0xff523723,image.getRGB(2,1),"multiply grayscale by the dry leaf tint");
        assertEquals(0xff487e33,image.getRGB(0,0),"ground remains visible");
        assertEquals(0xff487e33,image.getRGB(15,15));
        var angled=textures.face("test:euler",21,0);
        assertEquals(32,count(angled));
        assertEquals(2,angled.height(0,15));
    }

    @Test void overviewBlendsLitterWithoutChangingItsDetailedTint() throws Exception {
        var layers=new ColumnLayers.Layer[256];
        var sample=new TileStore.Sample("overworld",0,0,new int[256],new short[256],
                new byte[256],new String[256],layers);
        int dry=0xffa36d46, grass=0xff79c05a;
        Arrays.fill(sample.colors(),grass);
        Arrays.fill(sample.heights(),(short)77);
        sample.colors()[0]=dry;
        sample.heights()[0]=78;
        sample.materials()[0]=22;
        sample.states()[0]="minecraft:leaf_litter,facing=north,segment_amount=1";
        layers[0]=new ColumnLayers.Layer("test:floor",grass,1,1,null,dry);
        int blended=TileStore.shade(sample,0);
        assertEquals(0xff000000|Terrain.blend(grass,dry,11),blended);
        assertEquals(grass,TileStore.shade(sample,1),"no false slope from a thin overlay");
        Path file=root.resolve("forest.png");
        var tile=new SurfaceTile(file);
        tile.set(0,0,blended,(byte)22,(short)78,sample.states()[0]);
        tile.layers.set(0,layers[0]);
        tile.save(file);
        assertEquals(blended,ImageIO.read(new ByteArrayInputStream(SurfaceTile.overview(file))).getRGB(0,0));
        var detail=ImageIO.read(new ByteArrayInputStream(render(new SurfaceTile(file),pack()).png()));
        assertEquals(0xff523723,detail.getRGB(2,1));
        assertEquals(grass,detail.getRGB(4,4));
    }

    @Test void caneUsesTheActualSpriteAndShowsTheGroundRegardlessOfAge() throws Exception {
        var textures=pack();
        var tile=new SurfaceTile(root.resolve("canal.png"));
        for(int age=0;age<=15;age++) {
            String key="minecraft:sugar_cane,age="+age;
            var face=textures.face(key,1,age);
            assertEquals(3,count(face));
            assertTrue(face.tint());
            assertEquals(0xff808080,face.pixel(16,2,1));
            assertEquals(0xff557722,face.pixel(16,7,7));
            assertEquals(0,face.height(5,7));
            tile.set(age,0,0xff91bd59,(byte)1,(short)80,key);
            tile.layers.set(age,new ColumnLayers.Layer("test:soil",0xff954721,5,1+age%3,null));
        }
        var image=ImageIO.read(new ByteArrayInputStream(render(tile,textures).png()));
        for(int age=0;age<=15;age++) {
            assertEquals(0xff495f2d,image.getRGB(age*16+2,1));
            assertEquals(0xff954721,image.getRGB(age*16+5,7));
        }
    }

    @Test void mixedModelOnlyTintsThePlant() throws Exception {
        var textures=pack();
        var tile=new SurfaceTile(root.resolve("pot.png"));
        String key="minecraft:potted_fern";
        tile.set(0,0,0xff91bd59,(byte)21,(short)70,key);
        tile.layers.set(0,new ColumnLayers.Layer("test:soil",0xff954721,5,1,null));
        var face=textures.face(key,21,1);
        assertNotNull(face.tintedPart());
        var image=ImageIO.read(new ByteArrayInputStream(render(tile,textures).png()));
        assertEquals(0xff050533,image.getRGB(5,5),"untinted pottery");
        assertEquals(0xff30580c,image.getRGB(7,7),"only the plant gets the grass tint");
        assertEquals(0xff954721,image.getRGB(0,0),"visible ground");
    }

    @Test void chestLidsAndDoubleSeamsFollowTheFacing() throws Exception {
        var textures=pack();
        for(String block:List.of("chest","trapped_chest","ender_chest","waxed_oxidized_copper_chest")) {
            String key="minecraft:"+block+",facing=";
            var south=textures.face(key+"south",6,0);
            assertEquals(198,count(south));
            assertEquals(0xff1c00ee,south.pixel(16,1,1),"outer surface of the lid");
            assertEquals(11,south.height(7,15));
            assertEquals(0,south.height(7,0));
            assertEquals(11,textures.face(key+"north",6,0).height(7,0));
            assertEquals(11,textures.face(key+"east",6,0).height(15,7));
            assertEquals(11,textures.face(key+"west",6,0).height(0,7));
        }
        var left=textures.face("minecraft:chest,facing=north,type=left",6,0);
        var right=textures.face("minecraft:chest,facing=north,type=right",6,0);
        assertEquals(14,left.height(15,7));
        assertEquals(14,right.height(0,7));
        assertEquals(0,left.height(0,7));
        assertEquals(0,right.height(15,7));
    }

    @Test void previousTilesRefreshNewCutoutsIncludingLowerLayers() throws Exception {
        var path=root.resolve("v3.png");
        var tile=new SurfaceTile(path);
        tile.set(0,0,0xff887766,(byte)6,(short)75,"minecraft:chest,type=single");
        tile.set(16,0,0xff887766,(byte)1,(short)75,"minecraft:sugar_cane,age=5");
        tile.set(32,0,0xff887766,(byte)21,(short)75,"minecraft:potted_fern");
        tile.set(48,0,0xff887766,(byte)16,(short)75,"minecraft:glass");
        tile.set(64,0,0xff668833,(byte)1,(short)75,"minecraft:bamboo,age=0,leaves=none");
        tile.layers.set(48,new ColumnLayers.Layer("minecraft:red_banner,rotation=2",0xffc03030,21,1,null));
        tile.save(path);
        layerVersion(path,3);
        var old=new SurfaceTile(path);
        assertArrayEquals(new int[]{0,1,2,3},old.missing(0));
        old.layers.legacy.clear(0);
        old.save(path);
        assertArrayEquals(new int[]{1,2,3},new SurfaceTile(path).missing(0));
    }

    @Test void bambooRetainsItsCapLeafColorsAndDistantGround() throws Exception {
        var textures=pack();
        String bamboo="minecraft:bamboo,age=1,leaves=";
        assertEquals(16,count(textures.face(bamboo+"none",1,0)));
        for (String size:List.of("small","large")) {
            var face=textures.face(bamboo+size,1,0);
            assertEquals(18,count(face));
            assertEquals(15,face.height(2,1));
            assertEquals(16,face.height(7,7));
            assertEquals(0,face.height(0,0));
            assertFalse(face.tint());
        }
        Path path=root.resolve("jungle.png");
        var tile=new SurfaceTile(path);
        tile.set(0,0,0xff59c93c,(byte)1,(short)94,bamboo+"large");
        var floor=new ColumnLayers.Layer("test:floor",0xff425630,1,14,null,0xff59c93c);
        tile.layers.set(0,floor);
        tile.save(path);
        var saved=new SurfaceTile(path);
        assertEquals(floor,saved.layers.get(0));
        assertArrayEquals(new int[0],saved.missing(0));
        var image=ImageIO.read(new ByteArrayInputStream(render(saved,textures).png()));
        assertEquals(0xff808080,image.getRGB(2,1),"precolored leaves");
        assertEquals(0xff070733,image.getRGB(7,7),"stalk above the crown");
        assertEquals(0xff425630,image.getRGB(0,0),"floor visible between leaves");
    }

    @Test void missingVineFloorUsesThePackUntilTheRealGroundArrives() throws Exception {
        var textures=pack();
        String vine="minecraft:vine,north=true";
        int tint=0xff30bb0b;
        var tile=new SurfaceTile(root.resolve("vines.png"));
        var edge=textures.face(vine,1,0);
        assertEquals(3,count(edge));
        assertEquals(0,edge.height(3,1),"preview must not cast a solid shadow");
        tile.set(0,0,tint,(byte)1,(short)82,vine);
        tile.set(1,0,tint,(byte)1,(short)82,vine);
        ColumnLayers.Layer run=null;
        for(int i=3;i>0;i--) run=new ColumnLayers.Layer(vine,tint,1,i,run,tint);
        tile.layers.set(1,run);
        var initial=render(tile,textures);
        var preview=ImageIO.read(new ByteArrayInputStream(initial.png()));
        for (int x:List.of(0,16)) {
            assertEquals(0xff248d08,preview.getRGB(x+3,1),"pack sprite multiplied by foliage tint");
            assertNotEquals(tint,preview.getRGB(x+4,1),"transparent gaps must not show raw lime");
        }
        tile.layers.set(1,new ColumnLayers.Layer("test:floor",0xff665544,6,17,null,tint));
        var updated=render(tile,textures);
        assertNotEquals(initial.filename,updated.filename);
        var image=ImageIO.read(new ByteArrayInputStream(updated.png()));
        assertEquals(0xff665544,image.getRGB(19,1),"replace the preview with the real floor");
        assertEquals(0xff248d08,image.getRGB(19,0),"keep the attachment along the edge");
        assertEquals(0xff248d08,image.getRGB(3,1),"the other column is still unresolved");
    }

    @Test void v2SurveysRefreshOnlyChunksWithVerticalPlants() throws Exception {
        var path=root.resolve("old-jungle.png");
        var tile=new SurfaceTile(path);
        tile.set(0,0,0xff668833,(byte)1,(short)80,"minecraft:bamboo,age=1,leaves=large");
        tile.set(16,0,0xff668833,(byte)1,(short)80,"minecraft:vine,north=true");
        tile.set(0,32,0xff668833,(byte)1,(short)80,"minecraft:sugar_cane,age=0");
        tile.set(32,0,0xff668833,(byte)6,(short)80,"minecraft:bamboo_planks");
        tile.set(48,0,0xff668833,(byte)2,(short)80,"minecraft:jungle_leaves,persistent=true");
        tile.save(path);
        layerVersion(path,2);
        var old=new SurfaceTile(path);
        assertArrayEquals(new int[]{0,1,32},old.missing(0));
        old.layers.legacy.clear(0);
        old.save(path);
        assertArrayEquals(new int[]{1,32},new SurfaceTile(path).missing(0));
    }

    private static void layerVersion(Path path,int version) throws IOException {
        var png=Files.readAllBytes(path);
        var bytes=ByteBuffer.wrap(png);
        int at=33;
        while(bytes.getInt(at+4)!=ColumnLayers.TAG) at+=12+bytes.getInt(at);
        int size=bytes.getInt(at);
        png[at+8]=(byte)version;
        bytes.putInt(at+8+size,SurfaceTile.crc(ColumnLayers.TAG,Arrays.copyOfRange(png,at+8,at+8+size)));
        Files.write(path,png);
    }

    @Test void oldSurveysRefreshOnlyMappedChunksAndPreserveLongStates() throws Exception {
        Path path=root.resolve("old.png");
        var tile=new SurfaceTile(path);
        String state="minecraft:chiseled_bookshelf,facing=north";
        for(int i=0;i<6;i++) state+=",slot_"+i+"_occupied=false";
        assertTrue(state.length()>128);
        tile.set(19,3,0xff665544,(byte)6,(short)71,state);
        tile.set(0,0,0xff915936,(byte)21,(short)78,"minecraft:leaf_litter,facing=north");
        tile.save(path);
        assertEquals(state,new SurfaceTile(path).states[3*256+19]);
        layerVersion(path,1);
        var old=new SurfaceTile(path);
        assertArrayEquals(new int[]{0,1},old.missing(0));
        old.layers.legacy.clear(0);
        old.save(path);
        assertArrayEquals(new int[]{1},new SurfaceTile(path).missing(0));
    }

    @Test void ladderFollowsSupportingEdgeAndExposesFloor() throws Exception {
        var textures=pack();
        var tile=new SurfaceTile(root.resolve("test.png"));
        String[] directions={"north","east","south","west"};
        for(int i=0;i<4;i++) {
            String state="minecraft:ladder,facing="+directions[i];
            tile.set(i,0,0xffcccccc,(byte)21,(short)70,state);
            tile.layers.set(i,new ColumnLayers.Layer("test:floor",0xff554422,6,1,null));
            assertEquals(16,count(textures.face(state,21,0)));
        }
        var image=ImageIO.read(new ByteArrayInputStream(render(tile,textures).png()));
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            assertEquals(z==15,image.getRGB(x,z)!=0xff554422);
            assertEquals(x==0,image.getRGB(16+x,z)!=0xff554422);
            assertEquals(z==0,image.getRGB(32+x,z)!=0xff554422);
            assertEquals(x==15,image.getRGB(48+x,z)!=0xff554422);
        }
    }

    @Test void oldCandleColumnsAreResurveyedSelectively() throws Exception {
        var textures=pack();
        String old="minecraft:candle,lit=false";
        String single="minecraft:candle,lit=false,candles=1";
        String group="minecraft:candle,candles=4,lit=false";
        assertEquals(16,count(textures.face(old,21,0)));
        assertEquals(16,count(textures.face(single,21,0)));
        assertEquals(36,count(textures.face(group,21,0)));
        Path file=root.resolve("candles.png");
        var tile=new SurfaceTile(file);
        tile.set(0,0,0xffcccccc,(byte)21,(short)70,old);
        tile.set(16,0,0xffcccccc,(byte)21,(short)70,"minecraft:glass");
        tile.layers.set(16,new ColumnLayers.Layer("minecraft:red_candle,lit=true",0xff662222,21,1,null));
        tile.set(32,0,0xffcccccc,(byte)21,(short)70,group);
        tile.set(48,0,0xffcccccc,(byte)21,(short)70,"minecraft:candle_cake,lit=false");
        tile.save(file);
        var restored=new SurfaceTile(file);
        assertArrayEquals(new int[]{0,1},restored.missing(0));
        restored.set(0,0,0xffcccccc,(byte)21,(short)70,single);
        restored.layers.set(16,new ColumnLayers.Layer("minecraft:red_candle,candles=2,lit=true",0xff662222,21,1,null));
        assertArrayEquals(new int[0],restored.missing(0));
    }

    @Test void uvDepthAndDirectionalConnections() throws Exception {
        var pack=pack();
        var lamp=pack.face("test:light",21,0);
        assertEquals(36,count(lamp));
        assertEquals(0xff000933,lamp.pixel(16,5,5));
        assertEquals(0xff010133,lamp.pixel(16,6,6));
        assertEquals(9,lamp.height(6,6));
        assertEquals(0,lamp.height(0,0));
        assertEquals(16,count(pack.face("test:fence",6,0)));
        for(int mask=0;mask<16;mask++) {
            String state="test:fence,north="+((mask&1)!=0)+",east="+((mask&2)!=0)
                    +",south="+((mask&4)!=0)+",west="+((mask&8)!=0);
            var face=pack.face(state,6,1);
            assertEquals(16+12*Integer.bitCount(mask),count(face));
            assertEquals((mask&1)!=0,face.height(7,0)>0);
            assertEquals((mask&2)!=0,face.height(15,8)>0);
            assertEquals((mask&4)!=0,face.height(8,15)>0);
            assertEquals((mask&8)!=0,face.height(0,7)>0);
            assertEquals(16,face.height(7,7));
        }
        long previous=0;
        for(int stage=0;stage<8;stage++) {
            long area=count(pack.face("test:wheat,age="+stage,13,0));
            assertTrue(area>previous && area<256,"stage "+stage);
            previous=area;
        }
    }

    private static DetailRenderer render(SurfaceTile tile,BlockTextures textures) throws IOException {
        var options=new Settings.Render("default",16,true,50,true,false,false,true);
        return new DetailRenderer(new DetailRenderer.Key("overworld",16,0,0),
                k->k.x()==0 && k.z()==0?tile:null,textures,options);
    }

    @Test void layeredPixelsPersistAndInvalidate() throws Exception {
        var textures=pack();
        var file=root.resolve("data.png");
        var tile=new SurfaceTile(file);
        tile.set(0,0,0xffdddddd,(byte)21,(short)66,"test:light");
        var soil=new ColumnLayers.Layer("test:soil",0xff554422,14,2,null);
        var fence=new ColumnLayers.Layer("test:fence,north=true",0xff553300,6,1,soil);
        tile.layers.set(0,fence);
        var before=render(tile,textures);
        var image=ImageIO.read(new ByteArrayInputStream(before.png()));
        assertEquals(0xff010133,image.getRGB(6,6));
        assertEquals(0xff070133,image.getRGB(7,1));
        assertEquals(0xff554422,image.getRGB(0,0));
        tile.save(file);
        var restored=new SurfaceTile(file);
        assertEquals(fence,restored.layers.get(0));
        assertArrayEquals(new int[0],restored.missing(0));
        assertEquals(before.filename,render(restored,textures).filename);
        restored.layers.set(0,null);
        assertNotEquals(before.filename,render(restored,textures).filename);
        byte[] png=Files.readAllBytes(file);
        assertFalse(new String(SurfaceTile.overview(file),StandardCharsets.ISO_8859_1).contains("lyLS"));
        // Simulate a v0.5 surface that already has state IDs but no lower layers.
        int at=33;
        while(ByteBuffer.wrap(png).getInt(at+4)!=ColumnLayers.TAG)
            at+=12+ByteBuffer.wrap(png).getInt(at);
        int after=at+12+ByteBuffer.wrap(png).getInt(at);
        try(var out=Files.newOutputStream(file)) {
            out.write(png,0,at);out.write(png,after,png.length-after);
        }
        assertArrayEquals(new int[]{0},new SurfaceTile(file).missing(0));
        png[at+10]^=1;
        Files.write(file,png);
        assertThrows(IOException.class,()->new SurfaceTile(file));
    }
}
