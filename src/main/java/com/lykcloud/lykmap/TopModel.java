package com.lykcloud.lykmap;

import com.google.gson.*;
import java.util.Arrays;

/** Bake block geometry once per model variant, in the pack's 0..16 coordinate system. */
final class TopModel {
    final int[] pixels = new int[256];
    private final double[] depth = new double[256];
    boolean drawn;
    private final boolean[] tintMask = new boolean[256];
    int[][] vineSprite;

    TopModel() { Arrays.fill(depth,Double.NEGATIVE_INFINITY); }

    // Preserve the visible silhouette for lighting. Zero denotes an uncovered pixel.
    byte[] heights() {
        byte[] result=new byte[256];
        boolean cube=true;
        for(int i=0;i<256;i++) {
            if ((pixels[i]>>>24)!=0) result[i]=(byte)Math.clamp(Math.round(depth[i]),1,32);
            if (result[i]!=16) cube=false;
        }
        return cube ? null : result;
    }

    private record Point(double x,double y,double z) {
        static Point read(JsonArray v) {
            return new Point(v.get(0).getAsDouble(),v.get(1).getAsDouble(),v.get(2).getAsDouble());
        }
        private static final String[] AXES={"x","y","z"};
        Point rotate(Point o,String axis,double degrees,boolean rescale) {
            double angle=Math.toRadians(degrees), cos=Math.cos(angle),sin=Math.sin(angle);
            if (rescale && Math.abs(cos)>.001) {
                sin/=cos;
                cos=1;
            }
            double u=x-o.x,v=y-o.y,w=z-o.z;
            return switch(axis) {
                case "x" -> new Point(x,o.y+v*cos-w*sin,o.z+w*cos+v*sin);
                case "y" -> new Point(o.x+u*cos+w*sin,y,o.z+w*cos-u*sin);
                case "z" -> new Point(o.x+u*cos-v*sin,o.y+v*cos+u*sin,z);
                default -> this;
            };
        }
        Point transform(JsonObject rotation,int pitch,int yaw) {
            double a=x,b=y,c=z;
            if (rotation!=null) {
                Point o=read(rotation.getAsJsonArray("origin"));
                // Newer models (e.g. hanging signs) also support Euler rotations.
                if (rotation.has("axis")) {
                    return rotate(o,rotation.get("axis").getAsString(),rotation.get("angle").getAsDouble(),
                            rotation.has("rescale") && rotation.get("rescale").getAsBoolean()).transform(null,pitch,yaw);
                }
                Point p=this;
                for(String axis:AXES) if(rotation.has(axis))
                    p=p.rotate(o,axis,rotation.get(axis).getAsDouble(),false);
                return p.transform(null,pitch,yaw);
            }
            for(int n=0;n<pitch;n++) { double old=b; b=16-c; c=old; }
            for(int n=0;n<yaw;n++) { double old=a; a=16-c; c=old; }
            return new Point(a,b,c);
        }
    }

    // Texture origin and two adjacent corners, followed by the implicit UV rectangle.
    private record Quad(Point o,Point u,Point v,double left,double top,double right,double bottom) {}
    private static Quad quad(String side,Point a,Point b) {
        double x=a.x,y=a.y,z=a.z,X=b.x,Y=b.y,Z=b.z;
        return switch(side) {
            case "up" -> new Quad(new Point(x,Y,z),new Point(X,Y,z),new Point(x,Y,Z),x,z,X,Z);
            case "down" -> new Quad(new Point(x,y,Z),new Point(X,y,Z),new Point(x,y,z),x,16-Z,X,16-z);
            case "north" -> new Quad(new Point(X,Y,z),new Point(x,Y,z),new Point(X,y,z),16-X,16-Y,16-x,16-y);
            case "south" -> new Quad(new Point(x,Y,Z),new Point(X,Y,Z),new Point(x,y,Z),x,16-Y,X,16-y);
            case "west" -> new Quad(new Point(x,Y,z),new Point(x,Y,Z),new Point(x,y,z),z,16-Y,Z,16-y);
            case "east" -> new Quad(new Point(X,Y,Z),new Point(X,Y,z),new Point(X,y,Z),16-Z,16-Y,16-z,16-y);
            default -> null;
        };
    }

    void paint(JsonObject element, String side, JsonObject face, int[] texture, boolean tint,
               int pitch, int yaw, boolean lock) {
        Quad q=quad(side,Point.read(element.getAsJsonArray("from")),Point.read(element.getAsJsonArray("to")));
        if(q==null)return;
        var rotation=element.getAsJsonObject("rotation");
        Point o=q.o.transform(rotation,pitch,yaw),u=q.u.transform(rotation,pitch,yaw),v=q.v.transform(rotation,pitch,yaw);
        double ux=u.x-o.x,uz=u.z-o.z,vx=v.x-o.x,vz=v.z-o.z;
        double det=ux*vz-uz*vx;
        if (!(det>1e-6)) return; // edge on or facing away
        double left=q.left,top=q.top,right=q.right,bottom=q.bottom;
        if (face.has("uv")) {
            var uv=face.getAsJsonArray("uv");
            left=uv.get(0).getAsDouble(); top=uv.get(1).getAsDouble();
            right=uv.get(2).getAsDouble(); bottom=uv.get(3).getAsDouble();
        }
        int turns=(face.has("rotation") ? face.get("rotation").getAsInt()/90 : 0);
        turns=Math.floorMod(turns,4);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            double dx=x+.5-o.x,dz=z+.5-o.z;
            double s=(dx*vz-dz*vx)/det,t=(dz*ux-dx*uz)/det;
            if(s<0 || t<0 || s>=1 || t>=1)continue;
            double height=o.y+s*(u.y-o.y)+t*(v.y-o.y);
            int i=z*16+x;
            if(height<depth[i])continue;
            for(int k=0;k<turns;k++) { double old=s;s=t;t=1-old; }
            double a=left+(right-left)*s,b=top+(bottom-top)*t;
            // Rotate the UV rectangle around the sprite center, preserving rail widths.
            if(lock)for(int k=0;k<yaw;k++){double old=a; a=16-b; b=old;}
            int tx=Math.clamp((int)Math.floor(a),0,15);
            int ty=Math.clamp((int)Math.floor(b),0,15);
            int color=texture[ty*16+tx];
            if((color>>>24)==0)continue;
            pixels[i]=color;
            depth[i]=height;
            drawn=true;
            tintMask[i]=tint;
        }
    }

    // Project the topmost opaque texel of each column along the supporting edge.
    void edge(int[] sprite, int side, boolean tint) {
        for (int x=0;x<16;x++) {
            int i=switch (side) {
                case 1 -> 15+16*x;
                case 2 -> 255-x;
                case 3 -> 16*(15-x);
                default -> x;
            };
            for (int y=0;y<16;y++) {
                int color=sprite[y*16+x];
                if ((color>>>24)==0) continue;
                if (16-y<depth[i]) break;
                pixels[i]=color;
                tintMask[i]=tint;
                depth[i]=16-y;
                drawn=true;
                break;
            }
        }
    }

    // Bamboo leaves are already colored in the pack. Draw their alpha mask
    // below the tip and leave transparent holes open to the surveyed ground.
    void bambooCrown(int[] sprite) {
        for(int i=0;i<256;i++) {
            if ((sprite[i]>>>24)==0 || depth[i]>=15) continue;
            pixels[i]=sprite[i];
            depth[i]=15;
            drawn=true;
        }
    }

    void portal(int[] sprite, boolean alongX) {
        for(int z=6;z<10;z++) for(int x=0;x<16;x++) {
            int i=alongX?z*16+x:x*16+z;
            pixels[i]=sprite[z*16+x];
            depth[i]=16;
            drawn=true;
        }
    }

    // Vertical sheets present no area to a straight-down camera. Keep the actual
    // sprite and alpha holes as a map symbol. Age counters (e.g. sugar cane)
    // must not distort the sprite or change its height. Stage models pick the art.
    void sprite(int[] pixels, boolean tint, int size, int yaw) {
        int offset=(16-size)/2;
        for(int v=0;v<size;v++)for(int u=0;u<size;u++) {
            int x=(u*16+8)/size, z=(v*16+8)/size;
            int height=size==16 ? 16-z : 16-v;
            plot(u+offset,v+offset,height,pixels[z*16+x],tint,yaw);
        }
    }

    // Four crop quads meet at (4,4), (12,4), (4,12) and (12,12).
    // Read the stage's actual image, keeping the opaque parts of each stalk
    // together rather than scattering its palette over generated petals.
    void crop(int[] pixels, boolean tint, int age, int maxAge) {
        int first=256,last=-1;
        for(int i=0;i<256;i++)if((pixels[i]>>>24)!=0) {
            first=Math.min(first,i/16);
            last=i/16;
        }
        if(last<0)return;
        double growth=age<0 ? (last-first+1)/16. : Math.clamp((double)age/maxAge,0,1);
        double radius=1.46+growth*2.92;
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            double dx=x%8-3.5,dz=z%8-3.5;
            if(dx*dx+dz*dz>radius*radius)continue;
            int u=Math.clamp((int)(8+8*dx/radius),0,15);
            int v=Math.clamp(first+(int)((last-first+1)*(.5+.5*dz/radius)),first,last);
            plot(x,z,Math.max(1,16-v),pixels[16*v+u],tint,0);
        }
        // Very young sprouts can be thinner than the projected sample grid.
        if(!drawn)sprite(pixels,tint,16,0);
    }

    void plot(int x,int z,int height,int color,boolean tint,int yaw) {
        if((color>>>24)==0)return;
        for(int n=0;n<yaw;n++){int old=x;x=15-z;z=old;}
        int i=z*16+x;
        if(depth[i]>height)return;
        pixels[i]=color;
        tintMask[i]=tint;
        depth[i]=height;
        drawn=true;
    }

    // State-dependent tints such as redstone power never use a biome color.
    void colorize(int rgb) {
        for(int i=0;i<pixels.length;i++)if(tintMask[i]) {
            int color=pixels[i], result=color&0xff000000;
            for(int shift=0;shift<=16;shift+=8)
                result|=(((color>>shift)&255)*((rgb>>shift)&255)+127)/255<<shift;
            pixels[i]=result;
            tintMask[i]=false;
        }
    }

    // Most models are either all tinted or entirely precolored. Only build a
    // second set of mip levels when both kinds survive depth testing.
    int[] tintedPixels() {
        boolean tinted=false,plain=false;
        for(int i=0;i<256;i++)if((pixels[i]>>>24)!=0) {
            if(tintMask[i])tinted=true;
            else plain=true;
        }
        if(!tinted)return null;
        if(!plain)return pixels;
        var part=pixels.clone();
        for(int i=0;i<256;i++)if(!tintMask[i])part[i]=0;
        return part;
    }
}
