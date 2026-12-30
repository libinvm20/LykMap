package com.lykcloud.lykmap;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.zip.*;

/** The only automatic source is this exact 26.4.1 template. Never publish arbitrary local ZIPs. */
final class DefaultPack {
    static final String FILENAME = "minecraft-default-resource-pack-template-original-26.4.1.zip";
    static final String ROUTE = "/textures/26.4.1.zip";
    static final String HASH = "0e3a78086b9e89fae86f73194e1b0b0e4441f14f997df8b1cdae83740746a128";
    private static final String SOURCE = "https://mediafilez.forgecdn.net/files/10393/570/" + FILENAME;
    private static final int SIZE = 5_805_588;
    private volatile byte[] data;
    private volatile String status = "loading";

    byte[] data() { return data; }
    String status() { return status; }

    DefaultPack(Path folder) {
        Thread.ofVirtual().name("LykMap-default-pack").start(() -> {
            try {
                Files.createDirectories(folder);
                var source = folder.resolve(FILENAME);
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
                    connection.setRequestProperty("User-Agent","LykMap/0.4.1");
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
                data = blocks(bytes);
                status = "ready";
                LykMap.LOG.info("LykMap default 26.4.1 block textures ready");
            } catch (Exception e) {
                status = "unavailable";
                LykMap.LOG.warn("LykMap default textures unavailable ({}). Place the original 26.4.1 ZIP at {} and run /lykmap reload.",
                        e.getMessage(),folder.resolve(FILENAME));
            }
        });
    }

    static byte[] verified(InputStream in) throws IOException, NoSuchAlgorithmException {
        var bytes = in.readNBytes(SIZE+1);
        if (bytes.length != SIZE || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(HASH))
            throw new IOException("Resource pack checksum mismatch");
        return bytes;
    }

    // Executed once for a verified archive. Only block resources reach the web layer.
    static byte[] blocks(byte[] verified) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var in = new ZipInputStream(new ByteArrayInputStream(verified));
             var zip = new ZipOutputStream(output)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                var name = entry.getName();
                if (!((name.startsWith("assets/minecraft/textures/block/") && name.endsWith(".png"))
                     || ((name.startsWith("assets/minecraft/models/block/") || name.startsWith("assets/minecraft/blockstates/"))
                         && name.endsWith(".json")))) continue;
                var item = new ZipEntry(name);
                item.setTimeLocal(java.time.LocalDateTime.of(2026,1,1,0,0));
                zip.putNextEntry(item);
                in.transferTo(zip);
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
