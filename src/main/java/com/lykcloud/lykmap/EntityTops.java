package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.function.Function;

/** Static top views for blocks whose JSON only names the break particles.
 * Reads pack sheets only. No world block entities, profiles or inventories. */
final class EntityTops {
    private EntityTops() {}

    private static int turns(Map<String,String> props) {
        return switch(props.getOrDefault("facing","south")) {
            case "west" -> 1;
            case "north" -> 2;
            case "east" -> 3;
            default -> 0;
        };
    }

    static boolean draw(TopModel model,String id,Map<String,String> props,
                        Function<String,BufferedImage> asset) {
        if(!id.startsWith("minecraft:"))return false;
        String block=id.substring(10);
        int yaw=turns(props);
        if(block.equals("chest") || block.endsWith("_chest")) {
            String metal=block.startsWith("waxed_")?block.substring(6):block;
            String kind=switch(metal) {
                case "chest" -> "normal";
                case "trapped_chest" -> "trapped";
                case "ender_chest" -> "ender";
                case "copper_chest" -> "copper";
                case "exposed_copper_chest" -> "copper_exposed";
                case "weathered_copper_chest" -> "copper_weathered";
                case "oxidized_copper_chest" -> "copper_oxidized";
                default -> null;
            };
            if(kind==null)return false;
            String type=props.getOrDefault("type","single");
            boolean left=type.equals("left"),right=type.equals("right");
            var sheet=asset.apply("chest/"+kind+(left?"_left":right?"_right":""));
            if(!valid(sheet,64,64))return false;
            // The first rectangle is the inside of the lid. The second is the
            // outside. A double lid extends to the seam on the joined side.
            int width=left||right?15:14;
            for(int z=0;z<14;z++)for(int x=0;x<width;x++)
                model.plot(x+(left?0:1),z+1,14,texel(sheet,64,14+width+x,z),false,yaw);
            for(int x=0;x<(left||right?1:2);x++)
                model.plot(left?0:right?15:7+x,15,11,texel(sheet,64,1+(left||right?1:2)+x,0),false,yaw);
            return model.drawn;
        }
        if(block.equals("shulker_box") || block.endsWith("_shulker_box")) {
            var suffix=block.equals("shulker_box")?"":"_"+block.substring(0,block.length()-12);
            var sheet=asset.apply("shulker/shulker"+suffix);
            if(!valid(sheet,64,64))return false;
            String facing=props.getOrDefault("facing","up");
            for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                int color=switch(facing) {
                    case "up" -> texel(sheet,64,16+x,z);
                    case "down" -> texel(sheet,64,32+x,28+15-z);
                    default -> texel(sheet,64,16+x,z<4 ? 48+z : 31-z);
                };
                // The lid has a notch in each side. The lower shell shows
                // through here when the box is placed on its side.
                if((color>>>24)==0 && z>=4 && z<8 && !facing.equals("up") && !facing.equals("down"))
                    color=texel(sheet,64,16+x,51-z);
                model.plot(x,z,16,color,false,yaw);
            }
            return model.drawn;
        }
        if(block.endsWith("copper_golem_statue")) {
            String name=block.replace("waxed_","").replace("copper_golem_statue","");
            String age=name.isEmpty()?"":"_"+name.substring(0,name.length()-1);
            var sheet=asset.apply("copper_golem/copper_golem"+age);
            if(!valid(sheet,64,64))return false;
            // The head and lightning rod are the dominant surfaces from above.
            for(int z=0;z<10;z++)for(int x=0;x<8;x++)
                model.plot(x+4,z+3,13,texel(sheet,64,10+x,z),false,yaw);
            for(int z=0;z<4;z++)for(int x=0;x<4;x++)
                model.plot(x+6,z+6,16,texel(sheet,64,41+x,z),false,yaw);
            return model.drawn;
        }
        if(block.equals("conduit")) {
            var sheet=asset.apply("conduit/base");
            if(!valid(sheet,32,16))return false;
            for(int z=0;z<6;z++)for(int x=0;x<6;x++)
                model.plot(5+x,5+z,11,texel(sheet,32,6+x,z),false,0);
            return model.drawn;
        }
        if(block.equals("decorated_pot")) {
            var sheet=asset.apply("decorated_pot/decorated_pot_base");
            if(!valid(sheet,32,32))return false;
            for(int z=0;z<14;z++)for(int x=0;x<14;x++) {
                boolean neck=x>=3 && x<11 && z>=3 && z<11;
                int color=neck ? texel(sheet,32,8+x-3,z-3) : texel(sheet,32,x,13+z);
                model.plot(x+1,z+1,neck?16:13,color,false,0);
            }
            return model.drawn;
        }
        boolean wall=block.contains("_wall_");
        if(block.endsWith("_banner")) {
            var sheet=asset.apply("banner/base");
            if(!valid(sheet,64,64))return false;
            // Use the base dye only. Banner patterns are block entity data.
            int dye=dye(block.substring(0,block.indexOf(wall?"_wall_banner":"_banner")));
            int rotation=wall?yaw*4:Integer.parseInt(props.getOrDefault("rotation","0"));
            stamp(model,rotation,0,wall?0:7,16,2,16,(x,z)->{
                int color=texel(sheet,64,1+x*20/16,1+z);
                int rgb=color&0xff000000;
                for(int shift=0;shift<=16;shift+=8)
                    rgb|=(((color>>shift)&255)*((dye>>shift)&255)/255)<<shift;
                return rgb;
            });
            return model.drawn;
        }
        if(!block.endsWith("_head") && !block.endsWith("_skull"))return false;
        String face=switch(block.replace("_wall_","_")) {
            case "skeleton_skull" -> "skeleton/skeleton";
            case "wither_skeleton_skull" -> "skeleton/wither_skeleton";
            case "creeper_head" -> "creeper/creeper";
            case "player_head" -> "player/wide/steve";
            case "zombie_head" -> "zombie/zombie";
            case "piglin_head" -> "piglin/piglin";
            case "dragon_head" -> "enderdragon/dragon";
            default -> null;
        };
        if(face==null)return false;
        var sheet=asset.apply(face);
        boolean dragon=block.startsWith("dragon_");
        int width=block.startsWith("piglin_")?10:8,scale=dragon?2:1;
        int size=dragon?256:64;
        if(!valid(sheet,size,dragon?256:32) && !valid(sheet,size,size))return false;
        int rotation=wall?yaw*4:Integer.parseInt(props.getOrDefault("rotation","0"));
        stamp(model,rotation,8-width/2,wall?0:4,width,8,wall?12:8,
                (x,z)->texel(sheet,size,(8+x)*scale,z*scale));
        return model.drawn;
    }

    // Vanilla sheets use logical pixel coordinates. Accept proportional HD replacements.
    private static boolean valid(BufferedImage image,int width,int height) {
        return image!=null && image.getWidth()*height==image.getHeight()*width;
    }
    private static int texel(BufferedImage image,int width,int u,int v) {
        int size=image.getWidth();
        return image.getRGB((2*u+1)*size/(2*width),(2*v+1)*size/(2*width));
    }
    private static void stamp(TopModel m,int rotation,int ox,int oz,int width,int height,int y,
                              java.util.function.IntBinaryOperator pixel) {
        double angle=rotation*Math.PI/8,c=Math.cos(angle),s=Math.sin(angle);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            int u=(int)Math.floor(8+c*(x-7.5)+s*(z-7.5))-ox;
            int v=(int)Math.floor(8-s*(x-7.5)+c*(z-7.5))-oz;
            if(u>=0 && v>=0 && u<width && v<height)m.plot(x,z,y,pixel.applyAsInt(u,v),false,0);
        }
    }
    private static int dye(String name) {
        return switch(name) {
            case "orange" -> 0xf9801d;
            case "magenta" -> 0xc74ebd;
            case "light_blue" -> 0x3ab3da;
            case "yellow" -> 0xfed83d;
            case "lime" -> 0x80c71f;
            case "pink" -> 0xf38baa;
            case "gray" -> 0x474f52;
            case "light_gray" -> 0x9d9d97;
            case "cyan" -> 0x169c9c;
            case "purple" -> 0x8932b8;
            case "blue" -> 0x3c44aa;
            case "brown" -> 0x835432;
            case "green" -> 0x5e7c16;
            case "red" -> 0xb02e26;
            case "black" -> 0x1d1d21;
            default -> 0xf9fffe;
        };
    }
}
