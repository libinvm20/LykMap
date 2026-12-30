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
    private final Settings.Render options;
    private final BlockTextures pack;
    final String filename;
    boolean empty=true;

    DetailRenderer(Key key, Source source, BlockTextures pack, Settings.Render options) throws IOException {
        this.key=key;this.pack=pack;this.options=options;
        span=key.span();stride=span+2*PAD;
        x0=key.x()*span;z0=key.z()*span;
        int n=stride*stride;
        colors=new int[n];heights=new int[n];kinds=new int[n];states=new String[n];
        java.util.Arrays.fill(heights,Integer.MIN_VALUE);
        // Hash the exact source columns and surrounding halo. Changing an unrelated chunk
        // in the same overview tile does not invalidate this PNG, even across restarts.
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
        digest.update(("v1/"+pack.version+"/"+options+"/"+key).getBytes(StandardCharsets.UTF_8));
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
                    }
                }
            }
        }
        var bytes=new ByteArrayOutputStream(n*10);
        try(var out=new DataOutputStream(bytes)) {
            String last=null;
            for(int i=0;i<n;i++) {
                out.writeInt(colors[i]);out.writeInt(heights[i]);out.writeByte(kinds[i]);
                if(states[i]==null)out.writeByte(0);
                else if(states[i].equals(last))out.writeByte(1);
                else {out.writeByte(2);out.writeUTF(states[i]);}
                last=states[i];
            }
        }
        filename=HexFormat.of().formatHex(digest.digest(bytes.toByteArray()))+".png";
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
    private int slope(int h,int j) {
        return heights[j]==Integer.MIN_VALUE?0:Math.clamp(h-heights[j],-2,2);
    }
    private static int channel(double v) { return Math.clamp((int)(v+.5),0,255); }

    private void block(int[] output,int x,int z) {
        int i=(z+PAD)*stride+x+PAD,c=colors[i];
        if(c==0)return;
        int q=key.q(),kind=kinds[i],h=heights[i],seed=seed(x0+x,z0+z);
        var face=pack.face(states[i],kind,seed);
        boolean water=kind==3,leaf=kind==2;
        double shade=1;
        int north=0,west=0,south=0,east=0;
        if(h!=Integer.MIN_VALUE) {
            int dn=slope(h,i-stride),dw=slope(h,i-1),ds=slope(h,i+stride),de=slope(h,i+1);
            if(options.terrainShading()) {
                north=dn*24;west=dw*19;south=-Math.abs(ds)*15;east=-Math.abs(de)*11;
                for(int s=1;s<=PAD;s++) {
                    int j=i-stride*s-(int)Math.round(.7*s);
                    if(heights[j]>=h+s) {
                        shade-=(.31-s*.039)*(kinds[j]==2 ? .84 : 1);
                        break;
                    }
                }
            }
            if(options.ambientOcclusion())
                shade+=.023*(Math.min(0,dn)+Math.min(0,dw)+Math.min(0,ds)+Math.min(0,de));
        }
        if(water && options.terrainShading()) {
            if(kinds[i-stride]!=3 && kinds[i-stride]!=0)north=61;
            if(kinds[i-1]!=3 && kinds[i-1]!=0)west=49;
            if(kinds[i+stride]!=3 && kinds[i+stride]!=0)south=51;
            if(kinds[i+1]!=3 && kinds[i+1]!=0)east=47;
        }
        int base=c;
        if(face!=null && face.tint() && !options.biomeTint())
            base=water?0x3f76e4:leaf?0x5b9346:0x88b65b;
        int r=(base>>16)&255,g=(base>>8)&255,b=base&255;
        double tr=1,tg=1,tb=1;
        if(face!=null && face.tint()) {
            double divisor=water?177:leaf?169:174;
            tr=r/divisor;tg=g/divisor;tb=b/divisor;
        }
        int edge=q/4;
        for(int v=0;v<q;v++) {
            int offset=(z*q+v)*SIZE+x*q;
            double row=v<edge?north*(1-v/(double)edge):v>=q-edge?south*(1-(q-1-v)/(double)edge):0;
            for(int u=0;u<q;u++) {
                double rim=row+(u<edge?west*(1-u/(double)edge):u>=q-edge?east*(1-(q-1-u)/(double)edge):0);
                double light=shade*(1+rim*.004);
                int p=face==null?base:face.pixel(q,u,v);
                double alpha=face==null || (water && !options.transparentWater())?1:(p>>>24)/255.;
                // Blend the still-water texture over the sampled depth color, and fill
                // leaf cutouts with a darker canopy. Never reveal hidden terrain.
                double behind=(1-alpha)*(leaf ? .5 : 1);
                output[offset+u]=0xff000000
                    | (channel((((p>>16)&255)*tr*alpha+r*behind)*light)<<16)
                    | (channel((((p>>8)&255)*tg*alpha+g*behind)*light)<<8)
                    | channel(((p&255)*tb*alpha+b*behind)*light);
            }
        }
    }

    byte[] png() throws IOException {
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
