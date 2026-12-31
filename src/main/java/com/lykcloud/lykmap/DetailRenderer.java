package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** A 256px detail tile plus the surface halo needed for edge lighting and short shadows. */
final class DetailRenderer {
    static final int PAD=4, SIZE=TileStore.SIZE;
    record Key(String world,int q,int x,int z) {
        int span() { return SIZE/q; }
        TileStore.Key parent() { return new TileStore.Key(world,Math.floorDiv(x,q),Math.floorDiv(z,q)); }
        int focus() { return ((Math.floorMod(z,q)*span()+span()/2)>>4)*16
                + ((Math.floorMod(x,q)*span()+span()/2)>>4); }
    }
    @FunctionalInterface interface Source { SurfaceTile read(TileStore.Key key) throws IOException; }

    private final Key key;
    private final int span, stride, x0, z0;
    private final int[] colors, heights, kinds;
    private final String[] states;
    private final ColumnLayers.Layer[] lower;
    private final Surface[] surfaces;
    private final int[] ground,ceiling;
    private record Surface(BlockTextures.Face face,int kind,int color,int y,Surface below) {}
    private final Settings.Render options;
    private final BlockTextures pack;
    final String filename;
    boolean empty=true;

    DetailRenderer(Key key, Source source, BlockTextures pack, Settings.Render options) throws IOException {
        this.key=key;this.pack=pack;this.options=options;
        span=key.span();stride=span+2*PAD;
        x0=key.x()*span;z0=key.z()*span;
        int n=stride*stride;
        lower=new ColumnLayers.Layer[n];
        surfaces=new Surface[n];
        ground=new int[n];
        ceiling=new int[n];
        colors=new int[n];heights=new int[n];kinds=new int[n];states=new String[n];
        java.util.Arrays.fill(heights,Integer.MIN_VALUE);
        // Hash the exact source columns and surrounding halo. Changing an unrelated chunk
        // in the same overview tile does not invalidate this PNG, even across restarts.
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
        digest.update((options.pixelStyle()+"/"+pack.version+"/"+key).getBytes(StandardCharsets.UTF_8));
        for(int tz=(z0-PAD)>>8;tz<=(z0+span+PAD-1)>>8;tz++) {
            for(int tx=(x0-PAD)>>8;tx<=(x0+span+PAD-1)>>8;tx++) {
                var tile=source.read(new TileStore.Key(key.world(),tx,tz));
                if(tile==null)continue;
                int left=tx*SIZE-x0,top=tz*SIZE-z0;
                for(int z=Math.max(-PAD,top);z<Math.min(span+PAD,top+SIZE);z++) {
                    for(int x=Math.max(-PAD,left);x<Math.min(span+PAD,left+SIZE);x++) {
                        int u=x-left,v=z-top,j=v*SIZE+u,i=(z+PAD)*stride+x+PAD;
                        int c=tile.image.getRGB(u,v);
                        if((c>>>24)==0)continue;
                        if(x>=0 && z>=0 && x<span && z<span)empty=false;
                        colors[i]=c;
                        kinds[i]=tile.data[j]&255;
                        if(kinds[i]!=0)
                            heights[i]=(short)((tile.data[j+SurfaceTile.N]&255)|(tile.data[j+2*SurfaceTile.N]<<8));
                        else kinds[i]=legacy(c);
                        states[i]=tile.states[j];
                        lower[i]=tile.layers.get(j);
                        if (lower[i]!=null && lower[i].topTint()!=0) colors[i]=lower[i].topTint();
                    }
                }
            }
        }
        try(var out=new DataOutputStream(new BufferedOutputStream(
                new DigestOutputStream(OutputStream.nullOutputStream(),digest)))) {
            String last=null;
            for(int i=0;i<n;i++) {
                out.writeInt(colors[i]);out.writeInt(heights[i]);out.writeByte(kinds[i]);
                if(states[i]==null)out.writeByte(0);
                else if(states[i].equals(last))out.writeByte(1);
                else {out.writeByte(2);out.writeUTF(states[i]);}
                last=states[i];
                for (var layer=lower[i];layer!=null;layer=layer.below()) {
                    out.writeByte(layer.depth());
                    out.writeInt(layer.color());
                    out.writeByte(layer.kind());
                    out.writeUTF(layer.state());
                }
                out.writeByte(0);
            }
        }
        filename=HexFormat.of().formatHex(digest.digest())+".png";
    }

    private static int legacy(int c) {
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        if(b>r*1.45 && b>g*1.1)return 3;
        if(g>r*1.06 && g>b*1.14)return g<144?2:1;
        if(r>g*1.9 && r>180 && b<70)return 12;
        if(r>b*1.45 && g>b*1.22)return r>200?4:r<120?14:5;
        return r>220 && b>217?11:7;
    }

    private static int seed(int x,int z) {
        int n=x*0x632be59b ^ z*0x85157af5;
        n=(n^(n>>>16))*0x7feb352d;
        n=(n^(n>>>15))*0x846ca68b;
        return n^(n>>>16);
    }
    private Surface resolve(ColumnLayers.Layer layer,int y,int seed) {
        if(layer==null)return null;
        return new Surface(pack.face(layer.state(),layer.kind(),seed),layer.kind(),layer.color(),
                y-layer.depth(),resolve(layer.below(),y,seed));
    }

    private void prepare() {
        for(int i=0;i<colors.length;i++) {
            ground[i]=heights[i];
            if(colors[i]==0) {ceiling[i]=Integer.MIN_VALUE;continue;}
            int seed=seed(x0+i%stride-PAD,z0+i/stride-PAD);
            var p=new Surface(pack.face(states[i],kinds[i],seed),kinds[i],colors[i],heights[i],
                    resolve(lower[i],heights[i],seed));
            surfaces[i]=p;
            ceiling[i]=Integer.MIN_VALUE;
            if(p.y!=Integer.MIN_VALUE) for(var caster=p;caster!=null;caster=caster.below) {
                if(caster.kind==3 || caster.kind==16) continue;
                int max=16;
                if(caster.face!=null && caster.face.heights()!=null) {
                    max=0;
                    for(byte value:caster.face.heights())max=Math.max(max,value);
                }
                ceiling[i]=Math.max(ceiling[i],caster.y*16+max);
            }
            // Do not bevel the entire ground square around a post, plant or pane.
            while(p.below!=null && p.kind!=3 && (p.face==null || p.face.heights()!=null || p.kind==16))
                p=p.below;
            ground[i]=p.y;
        }
    }

    private int slope(int h,int j) {
        return ground[j]==Integer.MIN_VALUE?0:Math.clamp(h-ground[j],-2,2);
    }
    private static int channel(double v) { return Math.clamp((int)(v+.5),0,255); }

    // Trace a short line toward the northwest sun in sixteenths of a block.
    // The halo covers the entire ray, including when it crosses an overview boundary.
    private double light(int i,int x,int z,int y) {
        for(int d=1;d<=PAD*16;d++) {
            int sx=x-(d*7+5)/10,sz=z-d;
            int j=i+(sx>>4)+(sz>>4)*stride;
            if(ceiling[j]<=y+d) {
                // Skip the remainder of an empty cell, but never skip a thin rail.
                d+=Math.min(sx&15,sz&15);
                continue;
            }
            for(var p=surfaces[j];p!=null;p=p.below) {
                if(p.y*16+32<=y+d)break;
                if(p.kind==3 || p.kind==16)continue;
                int h=p.face==null?16:p.face.height(sx&15,sz&15);
                if(h>0 && p.y*16+h>y+d) return 1-(.31-d*.0024)*(p.kind==2 ? .84 : 1);
            }
        }
        return 1;
    }

    private void block(int[] output,int x,int z) {
        int i=(z+PAD)*stride+x+PAD;
        if(surfaces[i]==null)return;
        int q=key.q(),h=ground[i];
        double shade=1;
        int north=0,west=0,south=0,east=0;
        if(h!=Integer.MIN_VALUE) {
            int dn=slope(h,i-stride),dw=slope(h,i-1),ds=slope(h,i+stride),de=slope(h,i+1);
            if(options.terrainShading()) {
                north=dn*24;west=dw*19;south=-Math.abs(ds)*15;east=-Math.abs(de)*11;
            }
            if(options.ambientOcclusion())
                shade+=.023*(Math.min(0,dn)+Math.min(0,dw)+Math.min(0,ds)+Math.min(0,de));
        }
        int edge=q/4;
        for(int v=0;v<q;v++) {
            int offset=(z*q+v)*SIZE+x*q;
            double row=v<edge?north*(1-v/(double)edge):v>=q-edge?south*(1-(q-1-v)/(double)edge):0;
            for(int u=0;u<q;u++) {
                double rim=row+(u<edge?west*(1-u/(double)edge):u>=q-edge?east*(1-(q-1-u)/(double)edge):0);
                int tx=(u*16+8)/q,tz=(v*16+8)/q;
                double r=0,g=0,b=0,remaining=1;
                // Front to back, so solid top pixels need no further work.
                for(var p=surfaces[i];p!=null && remaining>0;p=p.below) {
                    var face=p.face;
                    boolean water=p.kind==3,leaf=p.kind==2;
                    int base=p.color;
                    if(face!=null && face.tint() && !options.biomeTint())
                        base=water?0x3f76e4:leaf?0x5b9346:p.kind==22?0xa36d46:0x88b65b;
                    int pixel=face==null?base:face.pixel(q,u,v);
                    // Only the last unbacked vine needs a preview. Keep its real
                    // edge and never cover a surveyed floor or change shadow geometry.
                    boolean bareVine=p.below==null && face!=null && face.vineSprite()!=null;
                    if(bareVine && (pixel>>>24)==0)
                        pixel=face.vineSprite()[Integer.numberOfTrailingZeros(q)][v*q+u];
                    double alpha=face==null || (water && !options.transparentWater())?1:(pixel>>>24)/255.;
                    if(water && options.transparentWater() && p.below!=null)
                        alpha+= (1-alpha)*Math.min(1,(p.y-p.below.y-1)/8.);
                    double brightness=shade*(1+rim*.004);
                    if(options.terrainShading() && p.y!=Integer.MIN_VALUE && alpha>0) {
                        int height=face==null?16:face.height(tx,tz);
                        brightness*=light(i,tx,tz,p.y*16+height);
                    }
                    double weight=remaining*alpha*brightness;
                    int br=(base>>16)&255,bg=(base>>8)&255,bb=base&255;
                    // Biome colors multiply the sprite channels. Normalizing by the
                    // average sprite color washed out grass and blew out leaf highlights.
                    double divisor=water?177:255;
                    boolean tint=face!=null && face.tint();
                    if(tint && face.tintedPart()!=null && (pixel>>>24)>0) {
                        // Preserve untinted pixels (e.g. terracotta around a potted
                        // fern), including mip cells containing both materials.
                        int part=face.tintedPart()[Integer.numberOfTrailingZeros(q)][v*q+u];
                        double fraction=(part>>>24)/(double)(pixel>>>24);
                        r+=weight*(((pixel>>16)&255)+((part>>16)&255)*fraction*(br/divisor-1));
                        g+=weight*(((pixel>>8)&255)+((part>>8)&255)*fraction*(bg/divisor-1));
                        b+=weight*((pixel&255)+(part&255)*fraction*(bb/divisor-1));
                    } else {
                        r+=((pixel>>16)&255)*weight*(tint?br/divisor:1);
                        g+=((pixel>>8)&255)*weight*(tint?bg/divisor:1);
                        b+=(pixel&255)*weight*(tint?bb/divisor:1);
                    }
                    remaining*=1-alpha;
                    if(p.below==null && remaining>0) {
                        // Unavailable lower layers on old surveys must not paint yellow wheat squares.
                        if(p.kind==13){br=111;bg=73;bb=45;}
                        double back=remaining*brightness*(leaf || bareVine ? .5 : 1);
                        r+=br*back;g+=bg*back;b+=bb*back;
                    }
                }
                output[offset+u]=0xff000000 | channel(r)<<16 | channel(g)<<8 | channel(b);
            }
        }
    }

    byte[] png() throws IOException {
        prepare();
        var image=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int z=0;z<span;z++)for(int x=0;x<span;x++)block(pixels,x,z);
        var bytes=new ByteArrayOutputStream();
        try(var output=new MemoryCacheImageOutputStream(bytes)) {
            if(!ImageIO.write(image,"png",output))throw new IOException("Missing PNG encoder");
        }
        return bytes.toByteArray();
    }
}
