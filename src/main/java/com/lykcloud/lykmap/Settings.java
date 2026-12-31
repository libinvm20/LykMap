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
                int chunksPerTick, int pauseMillis, Render render,
                List<Marker> markers) {
    record Render(String texturePack, int pixelsPerBlock, boolean generateZoomLevels, int maxTileCacheMB,
                  boolean biomeTint, boolean terrainShading, boolean ambientOcclusion, boolean transparentWater) {
        // Each tile key already identifies its resolution. Only include settings that change its pixels.
        String pixelStyle() {
            return "v4-" + ((biomeTint ? 1 : 0) | (terrainShading ? 2 : 0)
                    | (ambientOcclusion ? 4 : 0) | (transparentWater ? 8 : 0));
        }

        static Render read(Properties p) {
            String mode = p.getProperty("renderMode","server").trim();
            if (!Set.of("server","overview").contains(mode))
                throw new IllegalArgumentException("renderMode must be server or overview");
            String pack = p.getProperty("texturePack","default").trim();
            if (!pack.equals("default") && !pack.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,119}\\.zip"))
                throw new IllegalArgumentException("texturePack must be default or a ZIP filename in config/lykmap");
            int q = number(p,"pixelsPerBlock",16,1,16);
            if (Integer.bitCount(q)!=1) throw new IllegalArgumentException("pixelsPerBlock must be 1, 2, 4, 8 or 16");
            return new Render(pack,mode.equals("overview") ? 1 : q,bool(p,"generateZoomLevels"),
                    number(p,"maxTileCacheMB",2048,0,65536),bool(p,"biomeTint"),bool(p,"terrainShading"),
                    bool(p,"ambientOcclusion"),bool(p,"transparentWater"));
        }
    }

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
            # Finished PNGs only. Use renderMode=overview for the lightweight base layer alone.
            renderMode=server
            # default or a local ZIP filename inside config/lykmap/
            texturePack=default
            pixelsPerBlock=16
            generateZoomLevels=true
            # Derived textures only. Zero disables persistent detail caching.
            maxTileCacheMB=2048
            biomeTint=true
            terrainShading=true
            ambientOcclusion=true
            transparentWater=true
            # Download the verified default pack if absent. No pack files are served to visitors.
            autoResourcePack=true
            # Refresh older mapped chunks without model layers when viewed at close zoom
            upgradeTiles=true
            # Enable only if every map viewer should see player names and live coordinates.
            showPlayers=false
            # Optional fields require showPlayers=true. Skins contact textures.minecraft.net.
            showSkins=false
            showHealth=false
            showArmor=false
            showHeldItem=false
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
        // Keep parameters out of every output, including command replies, errors and logs.
        String url = p.getProperty("publicUrl", "").trim().split("[?#]",2)[0];
        if (!url.isEmpty()) {
            URI uri;
            try { uri = URI.create(url); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid publicUrl"); }
            if (uri.getHost() == null || uri.getScheme() == null || !Set.of("https", "http").contains(uri.getScheme())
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
                bool(p, "showPlayers",false), bool(p, "showSkins",false),
                bool(p, "showHealth",false), bool(p, "showArmor",false), bool(p, "showHeldItem",false),
                number(p,"chunksPerTick",2,1,8), number(p,"pauseAboveMspt",45,10,50),
                Render.read(p), List.copyOf(markers));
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
        return bool(p,key,true);
    }

    private static boolean bool(Properties p, String key, boolean fallback) {
        return switch (p.getProperty(key, Boolean.toString(fallback)).trim().toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(key + " must be true or false");
        };
    }
}
