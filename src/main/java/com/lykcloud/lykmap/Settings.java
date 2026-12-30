package com.lykcloud.lykmap;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;

record Settings(String bind, int port, String publicUrl, String title, boolean autoStart, boolean autoResourcePack, boolean upgradeTiles,
                boolean players, boolean skins, boolean health, boolean armor, boolean heldItem,
                int chunksPerTick, int pauseMillis,
                List<Marker> markers) {
    record Marker(String name, String dimension, int x, int z, boolean spawn) {}
    static final Set<String> WORLDS = Set.of("overworld", "nether", "end");
    static final String DEFAULTS = """
            # LykMap | Edit this UTF-8 file and run /lykmap reload.
            # The HTTP server has no authentication. Keep it local behind an access-controlled proxy.
            bind=127.0.0.1
            port=8100
            publicUrl=
            title=Campfire SMP
            autoStart=true
            # Fetch and verify the default 26.4.1 block resources for browsers
            autoResourcePack=true
            # Refresh mapped chunks with missing block IDs when viewed at close zoom
            upgradeTiles=true
            showPlayers=true
            showSkins=true
            showHealth=true
            showArmor=true
            showHeldItem=true
            # Optional images: config/lykmap/logo.png and config/lykmap/favicon.png
            chunksPerTick=2
            pauseAboveMspt=45
            # Add one uniquely named property per marker. Dimensions: overworld, nether, end
            # marker.village=overworld,120,-45,Village
            # marker.hub=nether,0,0,Portal hub
            """;

    static Settings load(Path file) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, DEFAULTS, StandardCharsets.UTF_8);
        }
        var p = new Properties();
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { p.load(input); }
        String url = p.getProperty("publicUrl", "").trim();
        if (!url.isEmpty()) {
            var uri = URI.create(url);
            if (uri.getHost() == null || !Set.of("https", "http").contains(uri.getScheme())
                    || uri.getUserInfo() != null) throw new IllegalArgumentException("Invalid publicUrl");
        }
        String bind = p.getProperty("bind", "127.0.0.1").trim();
        if (bind.isBlank()) throw new IllegalArgumentException("bind cannot be blank");
        var markers = new ArrayList<Marker>();
        for (String key : p.stringPropertyNames().stream().sorted().toList()) {
            if (!key.startsWith("marker.")) continue;
            String[] a = p.getProperty(key).split(",", 4);
            if (a.length != 4 || !WORLDS.contains(a[0].trim()) || a[3].isBlank())
                throw new IllegalArgumentException("Invalid " + key + " (dimension,x,z,label)");
            markers.add(new Marker(a[3].trim(), a[0].trim(), coordinate(a[1]), coordinate(a[2]), false));
        }
        return new Settings(bind, number(p, "port", 8100, 1, 65535), url,
                p.getProperty("title", "Campfire SMP").trim(), bool(p,"autoStart"),
                bool(p,"autoResourcePack"), bool(p,"upgradeTiles"),
                bool(p, "showPlayers"), bool(p, "showSkins"),
                bool(p, "showHealth"), bool(p, "showArmor"), bool(p, "showHeldItem"),
                number(p,"chunksPerTick",2,1,8), number(p,"pauseAboveMspt",45,10,50),
                List.copyOf(markers));
    }

    // Do not broadcast credentials or other parameters from a proxy URL to viewers.
    String shareUrl() {
        return publicUrl.split("[?#]",2)[0];
    }

    String url() {
        String host = bind.contains(":") && !bind.startsWith("[") ? "[" + bind + "]" : bind;
        return publicUrl.isEmpty() ? "http://" + host + ":" + port + "/" : publicUrl;
    }

    private static int coordinate(String value) {
        int n = Integer.parseInt(value.trim());
        if (Math.abs((long)n) > 30_000_000) throw new IllegalArgumentException("Invalid marker coordinate");
        return n;
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        int n = Integer.parseInt(p.getProperty(key, "" + fallback).trim());
        if (n < min || n > max) throw new IllegalArgumentException(key + " must be " + min + " to " + max);
        return n;
    }

    private static boolean bool(Properties p, String key) {
        return switch (p.getProperty(key, "true").trim().toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(key + " must be true or false");
        };
    }
}
