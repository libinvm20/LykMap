package com.lykcloud.lykmap;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** HTTP operates exclusively on published data. No Minecraft objects are accessed here. */
final class MapHttp implements AutoCloseable {
    record Player(String name, String dimension, int x, int y, int z, String skin,
                  Float health, Float maxHealth, Integer armor, String heldItem) {}
    record Border(double minX, double minZ, double maxX, double maxZ) {}
    record State(String title, String status, List<Player> players, List<Settings.Marker> markers,
                 TileStore.Changes changes, long dayTime, String weather, Map<String,Border> borders,
                 String publicUrl, int branding, TileStore.Rendering rendering) {}
    private record Asset(String type, byte[] bytes) {}

    record Branding(Asset logo, Asset favicon) {
        static Branding read(Path folder, Path gameDir) throws IOException {
            Asset logo = png(folder.resolve("logo.png"));
            if (logo == null) logo = png(gameDir.resolve("server-icon.png"));
            Asset favicon = png(folder.resolve("favicon.png"));
            return new Branding(logo, favicon == null ? logo : favicon);
        }
        int revision() {
            int a = logo == null ? 0 : Arrays.hashCode(logo.bytes);
            int b = favicon == null ? 0 : Arrays.hashCode(favicon.bytes);
            return 31*a + b;
        }
        private static Asset png(Path file) throws IOException {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null;
            try (var input = Files.newInputStream(file)) {
                byte[] bytes = input.readNBytes(1_048_577);
                if (bytes.length < 33 || bytes.length > 1_048_576) return invalid(file);
                var header = java.nio.ByteBuffer.wrap(bytes);
                if (header.getLong() != 0x89504e470d0a1a0aL || header.getInt() != 13
                        || header.getInt() != 0x49484452) return invalid(file);
                int w = header.getInt(), h = header.getInt();
                if (w < 1 || h < 1 || w > 2048 || h > 2048) return invalid(file);
                return new Asset("image/png",bytes);
            }
        }
        private static Asset invalid(Path path) {
            LykMap.LOG.warn("Ignoring invalid or oversized LykMap PNG {}", path);
            return null;
        }
    }

    private static final Gson JSON = new Gson();
    private static final Pattern TILE = Pattern.compile("/tiles/(overworld|nether|end)/(-?\\d{1,6})/(-?\\d{1,6})\\.png");
    private static final Pattern DETAIL = Pattern.compile("/tiles/(overworld|nether|end)/(2|4|8|16)/(-?\\d{1,7})/(-?\\d{1,7})\\.png");
    private final Path root;
    private final HttpServer http;
    private final Map<String,Asset> assets = new HashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore streams = new Semaphore(32);
    private final Semaphore requests = new Semaphore(48);
    private volatile Branding branding;
    private volatile TileStore tiles;
    private volatile boolean upgrade;

    void configure(TileStore store, boolean upgrade) {
        this.tiles=store;
        this.upgrade=upgrade;
    }

    private void detail(HttpExchange exchange, DetailRenderer.Key key) throws IOException {
        var store=tiles;
        if(store==null) { exchange.sendResponseHeaders(204,-1);return; }
        var file=key.parent().path(root);
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) {exchange.sendResponseHeaders(204,-1);return;}
        if(upgrade)store.inspect(key.parent(),key.focus());
        byte[] png;
        try { png=store.detail(key).get(5,TimeUnit.SECONDS); }
        catch(TimeoutException e){png=null;}
        catch(InterruptedException e){Thread.currentThread().interrupt();return;}
        catch(ExecutionException e){exchange.sendResponseHeaders(500,-1);return;}
        if(png==null) {
            exchange.getResponseHeaders().set("Retry-After","1");
            exchange.sendResponseHeaders(202,-1);
        } else if(png.length==0) exchange.sendResponseHeaders(204,-1);
        else image(exchange,png);
    }

    private static void image(HttpExchange exchange,byte[] png) throws IOException {
        String tag;
        try {
            tag="\""+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(png))+"\"";
        } catch(java.security.NoSuchAlgorithmException e) {throw new AssertionError(e);}
        exchange.getResponseHeaders().set("Cache-Control","private, no-cache, no-transform");
        exchange.getResponseHeaders().set("ETag",tag);
        if(tag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
            exchange.sendResponseHeaders(304,-1);return;
        }
        send(exchange,"image/png",png);
    }

    private volatile byte[] latest;
    private volatile boolean open = true;

    MapHttp(String bind, int port, Path root, State initial, Branding images) throws IOException {
        this.root = root;
        branding = images;
        asset("/", "index.html", "text/html; charset=utf-8");
        asset("/app.js", "app.js", "text/javascript; charset=utf-8");
        asset("/style.css", "style.css", "text/css; charset=utf-8");
        asset("/logo.svg", "logo.svg", "image/svg+xml");
        publish(initial);
        http = HttpServer.create(new InetSocketAddress(bind,port),64);
        http.setExecutor(executor);
        http.createContext("/", this::handle);
        http.start();
    }

    void rebrand(Branding next) { branding = next; }
    int port() { return http.getAddress().getPort(); }
    void publish(State state) {
        latest = JSON.toJson(state).getBytes(StandardCharsets.UTF_8);
        synchronized (this) { notifyAll(); }
    }
    private void asset(String route, String resource, String type) throws IOException {
        try (var in = getClass().getResourceAsStream("/web/" + resource)) {
            if (in == null) throw new IOException("Missing web resource " + resource);
            assets.put(route, new Asset(type, in.readAllBytes()));
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("X-Content-Type-Options","nosniff");
            headers.set("Referrer-Policy","no-referrer");
            headers.set("Cache-Control","no-store");
            headers.set("Content-Security-Policy", "default-src 'self'; img-src 'self' data: https://textures.minecraft.net; style-src 'self' 'unsafe-inline'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
            if (!exchange.getRequestMethod().equals("GET")) {
                headers.set("Allow","GET");
                exchange.sendResponseHeaders(405,-1);
                return;
            }
            String route = exchange.getRequestURI().getRawPath();
            if (route.equals("/events")) {
                if (!streams.tryAcquire()) { exchange.sendResponseHeaders(503,-1); return; }
                try { stream(exchange); }
                finally { streams.release(); }
                return;
            }
            if (!requests.tryAcquire()) { exchange.sendResponseHeaders(503,-1); return; }
            try {
                var high=DETAIL.matcher(route);
                if(high.matches()) {
                    detail(exchange,new DetailRenderer.Key(high.group(1),Integer.parseInt(high.group(2)),
                            Integer.parseInt(high.group(3)),Integer.parseInt(high.group(4))));
                    return;
                }
                if (route.equals("/api/state")) { send(exchange,"application/json",latest); return; }
                Asset a = assets.get(route);
                if (route.equals("/logo") || route.equals("/favicon")) {
                    a = route.equals("/logo") ? branding.logo : branding.favicon;
                    if (a == null) a = assets.get("/logo.svg");
                }
                if (a != null) { send(exchange, a.type, a.bytes); return; }
                var m = TILE.matcher(route);
                if (!m.matches()) { exchange.sendResponseHeaders(404,-1); return; }
                var key = new TileStore.Key(m.group(1),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)));
                Path file = key.path(root);
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    exchange.sendResponseHeaders(204,-1);
                    return;
                }
                if (Files.size(file) > 1_048_576L) { exchange.sendResponseHeaders(500,-1); return; }
                image(exchange,SurfaceTile.overview(Files.readAllBytes(file)));
            } finally { requests.release(); }
        }
    }

    private static void send(HttpExchange exchange, String type, byte[] data) throws IOException {
        exchange.getResponseHeaders().set("Content-Type",type);
        exchange.sendResponseHeaders(200,data.length);
        exchange.getResponseBody().write(data);
    }

    private void stream(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type","text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("X-Accel-Buffering","no");
        exchange.sendResponseHeaders(200,0);
        var out = exchange.getResponseBody();
        byte[] sent = null;
        while (open) {
            byte[] next = latest;
            if (next == sent) out.write(": keepalive\n\n".getBytes(StandardCharsets.UTF_8));
            else {
                out.write("data: ".getBytes(StandardCharsets.UTF_8));
                out.write(next);
                out.write('\n'); out.write('\n');
                sent = next;
            }
            out.flush();
            synchronized (this) {
                if (open && latest == sent) {
                    try { wait(10_000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
            }
        }
    }

    @Override public void close() {
        open = false;
        synchronized (this) { notifyAll(); }
        http.stop(0);
        executor.shutdownNow();
    }
}
