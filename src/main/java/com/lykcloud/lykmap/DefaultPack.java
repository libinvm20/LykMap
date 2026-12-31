package com.lykcloud.lykmap;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;


/** The only automatic source is this exact 26.4.1 template. Never publish arbitrary local ZIPs. */
final class DefaultPack {
    static final String FILENAME = "minecraft-default-resource-pack-template-original-26.4.1.zip";
    static final String HASH = "0e3a78086b9e89fae86f73194e1b0b0e4441f14f997df8b1cdae83740746a128";
    private static final String SOURCE = "https://mediafilez.forgecdn.net/files/10393/570/" + FILENAME;
    private static final int SIZE = 5_805_588;
    private volatile BlockTextures textures;
    private volatile String status = "loading";

    BlockTextures textures() { return textures; }
    String status() { return status; }

    DefaultPack(Path folder, String name, boolean download) {
        Thread.ofVirtual().name("LykMap-pack-loader").start(() -> {
            try {
                Files.createDirectories(folder);
                Path source = folder.resolve(name.equals("default") ? FILENAME : name);
                if (name.equals("default") && !download && Files.notExists(source)) {
                    status = "off";
                    return;
                }
                byte[] bytes;
                if (!name.equals("default")) {
                    try (var in = Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS)) {
                        bytes = in.readNBytes(32*1024*1024+1);
                    }
                    if (bytes.length > 32*1024*1024) throw new IOException("Pack exceeds 32 MiB");
                    byte[] base=null;
                    if(download && !name.equals(FILENAME)) {
                        try { base=template(folder,folder.resolve(FILENAME)); }
                        catch(IOException failure) {
                            LykMap.LOG.warn("Default textures unavailable. Using {} alone: {}",name,failure.getMessage());
                        }
                    }
                    textures=new BlockTextures(bytes,base);
                } else textures=new BlockTextures(template(folder,source));
                status = "ready";
                LykMap.LOG.info("LykMap server textures ready ({})",name);
            } catch (Exception e) {
                status = "unavailable";
                LykMap.LOG.warn("Cannot read {} textures ({}). Check {} and run /lykmap reload.",name,e.getMessage(),folder);
            }
        });
    }

    private static byte[] template(Path folder,Path source) throws IOException,NoSuchAlgorithmException {
        byte[] bytes;
        if (Files.exists(source,LinkOption.NOFOLLOW_LINKS)) {
            try (var in = Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS)) {
                bytes = verified(in);
            }
        } else {
            var connection = (HttpURLConnection) URI.create(SOURCE).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setRequestProperty("User-Agent","LykMap/0.6.5");
            try (var in = connection.getInputStream()) {
                bytes = verified(in);
            } finally { connection.disconnect(); }
            try {
                var temp = Files.createTempFile(folder,".pack-",".tmp");
                try {
                    Files.write(temp,bytes);
                    Files.move(temp,source);
                } finally { Files.deleteIfExists(temp); }
            } catch (IOException e) { LykMap.LOG.warn("Could not cache default textures: {}", e.getMessage()); }
        }
        return bytes;
    }

    static byte[] verified(InputStream in) throws IOException, NoSuchAlgorithmException {
        var bytes = in.readNBytes(SIZE+1);
        if (bytes.length != SIZE || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(HASH))
            throw new IOException("Resource pack checksum mismatch");
        return bytes;
    }
}
