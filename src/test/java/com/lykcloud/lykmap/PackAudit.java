package com.lykcloud.lykmap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;

/** Offline opt-in coverage check using the server registry and the unmodified template. */
public final class PackAudit {
    public static void main(String[] args) throws Exception {
        BlockTextures pack;
        try (var input=Files.newInputStream(Path.of(args[0]))) {
            pack=new BlockTextures(DefaultPack.verified(input));
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        int total=0, skipped=0, variants=0, missing=0;
        for (var block:BuiltInRegistries.BLOCK) {
            String id=BuiltInRegistries.BLOCK.getKey(block).getPath();
            for (var state:block.getStateDefinition().getPossibleStates()) {
                total++;
                String key=Terrain.describe(state).key();
                if (invisible(id,key)) {
                    skipped++;
                    continue;
                }
                var faces=pack.resolve(key);
                variants+=faces.size();
                if (faces.isEmpty() || faces.stream().anyMatch(face ->
                        Arrays.stream(face.levels()[4]).noneMatch(pixel -> (pixel>>>24)!=0))) {
                    if (missing++<20) System.err.println("No visible texture for "+key);
                }
            }
        }
        System.out.printf("%d states, %d intentionally invisible, %d resolved variants, %d missing%n",
                total,skipped,variants,missing);
        if (missing>0 || total==skipped) throw new AssertionError("Incomplete block texture coverage");
    }

    private static boolean invisible(String id,String key) {
        return switch (id) {
            case "air", "void_air", "cave_air", "structure_void" -> true;
            case "barrier", "light" -> key.contains(",waterlogged=false");
            default -> id.endsWith("_wall") && key.contains(",waterlogged=false")
                    && key.contains(",up=false") && key.contains(",north=none") && key.contains(",south=none")
                    && key.contains(",east=none") && key.contains(",west=none");
        };
    }
}
