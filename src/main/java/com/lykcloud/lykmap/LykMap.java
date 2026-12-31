package com.lykcloud.lykmap;

import com.google.gson.JsonParser;
import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.context.CommandContext;
import static net.minecraft.commands.arguments.IntegerArgument.getInteger;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LykMap implements ModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("LykMap");
    private static volatile Engine active;

    @Override public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(s -> active = new Engine(s));
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            try {
                var settings = Settings.load(active.config);
                if (settings.autoStart()) active.start(settings);
            } catch (Exception e) { LOG.error("Map offline. Fix configuration and run /lykmap start", e); }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            Engine e = active;
            active = null;
            if (e != null) e.stop();
        });
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk, generated) -> {
            Engine e = active;
            if (e != null) e.load(chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> {
            Engine e = active;
            if (e != null) e.unload(chunk);
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            Engine e = active;
            if (e != null && e.http != null) e.tick();
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            var root = Commands.literal("lykmap");
            for (String op : List.of("start","stop","status","render","pause","resume","reload","url","cancelrender")) {
                var node = Commands.literal(op).executes(c -> execute(c.getSource(), op));
                if (!op.equals("url")) node.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS));
                root.then(node);
            }
            var radius = Commands.literal("radiusrender")
                    .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS));
            var coord = IntegerArgument.integer(-30_000_000,30_000_000);
            var size = IntegerArgument.integer(1,RadiusRender.MAX_RADIUS);
            radius.then(Commands.argument("x_or_radius",coord)
                    .executes(c -> renderRadius(c,null,true))
                    .then(Commands.argument("z",coord).then(Commands.argument("radius",size)
                            .executes(c -> renderRadius(c,null,false)))));
            for (String world : Settings.WORLDS) {
                radius.then(Commands.literal(world).then(Commands.argument("x",coord)
                        .then(Commands.argument("z",coord).then(Commands.argument("radius",size)
                                .executes(c -> renderRadius(c,world,false))))));
            }
            root.then(radius);
            dispatcher.register(root);
        });
    }

    private static int renderRadius(CommandContext<CommandSourceStack> c, String dimension, boolean here) {
        var source = c.getSource();
        try {
            var e = active;
            if (e == null || e.http == null) throw new IllegalStateException("Stopped. Use /lykmap start");
            if (e.radius != null && !e.radius.finished())
                throw new IllegalStateException("A radius render is active. Check /lykmap status or use /lykmap cancelrender");
            ServerLevel world = dimension == null ? source.getLevel() : e.server.getLevel(switch (dimension) {
                case "nether" -> Level.NETHER;
                case "end" -> Level.END;
                default -> Level.OVERWORLD;
            });
            if (world == null) throw new IllegalArgumentException("Dimension unavailable");
            int x = here ? (int)Math.floor(source.getPosition().x) : getInteger(c,dimension == null ? "x_or_radius" : "x");
            int z = here ? (int)Math.floor(source.getPosition().z) : getInteger(c,"z");
            int size = getInteger(c,here ? "x_or_radius" : "radius");
            e.radius = new RadiusRender(world,x,z,size);
            String reply = "LykMap • " + e.radius.describe() + (e.paused ? " (paused)" : "");
            source.sendSuccess(() -> Component.literal(reply),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            source.sendFailure(Component.literal("LykMap • " + ex.getMessage()));
            return 0;
        }
    }

    // Keep on-view repairs and their browser notifications moving on the server
    // thread without advancing the world, even when no one is playing.
    public static void emptyServerTick(MinecraftServer server) {
        Engine e = active;
        if (e != null && e.server == server && e.http != null) e.tick();
    }

    public static void changed(LevelChunk chunk, BlockPos pos) {
        Engine e = active;
        if (e == null || !e.server.isSameThread() || e.http == null || e.pending.contains(chunk)) return;
        String world = e.loaded.get(chunk);
        if (world == null) return;
        if (world.equals("nether") || Terrain.visibleChange(chunk,pos))
            e.pending.add(chunk);
    }

    private static int execute(CommandSourceStack source, String op) {
        try {
            var e = active;
            if (e == null) throw new IllegalStateException("Server not ready");
            String reply = e.command(op);
            source.sendSuccess(() -> Component.literal("LykMap • " + reply),false);
            return 1;
        } catch (Exception ex) {
            source.sendFailure(Component.literal("LykMap • " + ex.getMessage()));
            if (!(ex instanceof IllegalStateException)) LOG.warn("Command failed: {}", op, ex);
            return 0;
        }
    }

    static String dimension(ResourceKey<Level> key) {
        if (key.equals(Level.OVERWORLD)) return "overworld";
        if (key.equals(Level.NETHER)) return "nether";
        if (key.equals(Level.END)) return "end";
        return null;
    }

    private static final Pattern TEXTURE = Pattern.compile("https?://textures\\.minecraft\\.net/texture/([a-fA-F0-9]{32,64})");
    static String texture(String encoded) {
        if (encoded.length() > 16384) return null;
        try {
            String value = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            var skin = JsonParser.parseString(value).getAsJsonObject()
                    .getAsJsonObject("textures").getAsJsonObject("SKIN");
            var match = TEXTURE.matcher(skin.get("url").getAsString());
            return match.matches() ? match.group(1) : null;
        } catch (RuntimeException ignored) { return null; }
    }

    static final class Engine {
        final MinecraftServer server;
        final Path config, cache;
        // These collections belong to the server thread and only contain chunks between load/unload.
        final Map<LevelChunk,String> loaded = new IdentityHashMap<>();
        final LinkedHashSet<LevelChunk> pending = new LinkedHashSet<>();
        final Map<UUID,String> skins = new HashMap<>();
        Settings settings;
        RadiusRender radius, upgrade;
        DefaultPack pack;

        void configureTextures() {
            var options=settings.render();
            boolean enabled=options.pixelsPerBlock()>1 && (settings.autoResourcePack() || !options.texturePack().equals("default"));
            pack=enabled?new DefaultPack(config.resolveSibling("lykmap"),options.texturePack(),settings.autoResourcePack()):null;
            if (!settings.upgradeTiles()) upgrade = null;
            tiles.configure(pack,options);
            http.configure(tiles,settings.upgradeTiles());
        }

        void tickScans() {
            // A manual radius scan has priority over on-view upgrades.
            RadiusRender job = radius;
            if (job == null || job.finished()) {
                if (!settings.upgradeTiles()) return;
                if (upgrade == null || upgrade.finished()) {
                    var next = tiles.nextUpgrade();
                    if (next == null) return;
                    var world = server.getLevel(switch (next.tile().dimension()) {
                        case "nether" -> Level.NETHER;
                        case "end" -> Level.END;
                        default -> Level.OVERWORLD;
                    });
                    if (world == null) return;
                    upgrade = new RadiusRender(world,next);
                }
                job = upgrade;
            }
            job.tick(tiles,chunk -> {
                if (loaded.containsKey(chunk)) pending.add(chunk);
                else load(chunk);
            });
        }
        int branding;
        MapHttp.Branding images() throws IOException {
            var folder = config.resolveSibling("lykmap");
            if (java.nio.file.Files.notExists(folder)) {
                try { java.nio.file.Files.createDirectories(folder); }
                catch (IOException ex) { LOG.warn("Cannot create optional branding directory {}",folder,ex); }
            }
            return MapHttp.Branding.read(folder, FabricLoader.getInstance().getGameDir());
        }
        MapHttp http;
        TileStore tiles;
        boolean paused, throttled;
        long nextUpdate, nextWarning;
        long sampled;

        Engine(MinecraftServer server) {
            this.server = server;
            config = FabricLoader.getInstance().getConfigDir().resolve("lykmap.properties");
            cache = server.getWorldPath(LevelResource.ROOT).resolve("lykmap/tiles");
        }

        void load(LevelChunk chunk) {
            String world = dimension(chunk.getLevel().dimension());
            if (world == null) return;
            loaded.put(chunk,world);
            if (http != null) pending.add(chunk);
        }
        void unload(LevelChunk chunk) {
            loaded.remove(chunk);
            pending.remove(chunk);
        }

        private void reportVisibility() {
            if (settings.players())
                LOG.warn("LykMap showPlayers=true publishes names and coordinates to every map viewer. "
                        + "Protect the map or set showPlayers=false in config/lykmap.properties.");
        }

        void start(Settings s) throws IOException {
            if (http != null) throw new IllegalStateException("Already running");
            var images = images();
            branding = images.revision();
            tiles = new TileStore(cache);
            settings = s;
            paused = throttled = false;
            sampled = 0;
            try { http = new MapHttp(s.bind(),s.port(),cache,snapshot(),images); }
            catch (IOException | RuntimeException ex) { tiles.close(); tiles = null; throw ex; }
            reportVisibility();
            configureTextures();
            http.publish(snapshot());
            pending.addAll(loaded.keySet());
            LOG.info("LykMap listening at {}:{} ({} loaded chunks)",s.bind(),s.port(),loaded.size());
        }

        void stop() {
            if (http != null) http.close();
            http = null;
            if (tiles != null) tiles.close();
            tiles = null;
            pack = null;
            radius = upgrade = null;
            pending.clear();
            skins.clear();
        }

        void reload() throws IOException {
            Settings candidate = Settings.load(config);
            var images = images();
            if (!settings.bind().equals(candidate.bind()) || settings.port() != candidate.port()) {
                // Bind first. If binding fails, the existing map stays reachable.
                MapHttp replacement = new MapHttp(candidate.bind(),candidate.port(),cache,
                        new MapHttp.State(candidate.title(),"starting",List.of(),List.of(),new TileStore.Changes(0,List.of()),
                                0,"clear",Map.of(),candidate.publicUrl(),images.revision(),tiles.rendering()),images);
                http.close();
                http = replacement;
            }
            branding = images.revision();
            http.rebrand(images);
            settings = candidate;
            reportVisibility();
            configureTextures();
            skins.clear();
            http.publish(snapshot());
        }

        String status() {
            if (http == null) return "stopped";
            return paused ? "paused" : throttled ? "throttled" : "live";
        }

        String command(String op) throws IOException {
            if (op.equals("start")) { start(Settings.load(config)); return "Started at " + settings.url(); }
            if (op.equals("status")) return status() + " | loaded " + loaded.size() +
                    (tiles == null ? "" : " | queued " + pending.size() + " | worker queue " + tiles.backlog()
                    + " | sampled " + sampled + " | PNG writes " + tiles.writes + " | I/O errors " + tiles.errors)
                    + " | textures " + (pack == null ? "off" : pack.status())
                    + (tiles == null ? "" : " | detail renders " + tiles.renders + " | cache hits " + tiles.hits
                    + " | cache KiB " + tiles.detailBytes()/1024)
                    + (upgrade == null ? "" : " | " + upgrade.describe())
                    + (radius == null ? "" : " | " + radius.describe());
            if (http == null) throw new IllegalStateException("Stopped. Use /lykmap start");
            return switch (op) {
                case "stop" -> { stop(); yield "Stopped"; }
                case "pause" -> { paused = true; tiles.hold(true); yield "Terrain paused. Player updates continue"; }
                case "resume" -> { paused = false; tiles.hold(throttled); yield "Automatic rendering enabled"; }
                case "reload" -> { reload(); yield "Configuration reloaded"; }
                case "cancelrender" -> {
                    if (radius == null || radius.finished()) throw new IllegalStateException("No active radius render");
                    radius = null;
                    yield "Radius render cancelled. Live updates continue";
                }
                case "render" -> {
                    pending.addAll(loaded.keySet());
                    yield pending.size() + " loaded chunks queued" + (paused ? " (paused)" : "");
                }
                case "url" -> settings.url();
                default -> throw new IllegalArgumentException("Unknown operation");
            };
        }

        void tick() {
            long now = System.nanoTime();
            long average = server.getAverageTickTimeNanos();
            throttled = shouldThrottle(throttled, average, settings.pauseMillis());
            tiles.hold(paused || throttled);
            if (now >= nextUpdate) {
                nextUpdate = now + 975_000_000L;
                http.publish(snapshot());
            }
            if (throttled || paused) return;
            long deadline = System.nanoTime() + 1_500_000L;
            tickScans();
            for (int i=0; i<settings.chunksPerTick() && !pending.isEmpty() && tiles.hasCapacity(); i++) {
                if (System.nanoTime() >= deadline) break;
                var chunk = pending.removeFirst();
                try {
                    if (tiles.offer(Terrain.sample(chunk, loaded.get(chunk)))) sampled++;
                    else pending.addFirst(chunk);
                } catch (RuntimeException ex) {
                    if (System.currentTimeMillis() > nextWarning) {
                        nextWarning = System.currentTimeMillis() + 30_000;
                        LOG.warn("Skipped unreadable chunk {}", chunk.getPos(), ex);
                    }
                }
            }
        }

        MapHttp.State snapshot() {
            var players = new ArrayList<MapHttp.Player>();
            var markers = new ArrayList<Settings.Marker>();
            var spawn = server.getRespawnData();
            String dimension = dimension(spawn.dimension());
            if (dimension != null)
                markers.add(new Settings.Marker("World spawn",dimension,spawn.pos().getX(),spawn.pos().getZ(),true));
            markers.addAll(settings.markers());
            var list = server.getPlayerList();
            skins.keySet().retainAll(list.getPlayersByUUID().keySet());
            if (settings.players()) for (ServerPlayer p : list.getPlayers()) {
                if (p.isSpectator() || p.isInvisible()) continue;
                String world = dimension(p.level().dimension());
                if (world == null) continue;
                String hash = null;
                if (settings.skins()) {
                    if (!skins.containsKey(p.getUUID())) {
                        var textures = p.getGameProfile().properties().get("textures");
                        skins.put(p.getUUID(), textures.isEmpty() ? null : texture(textures.iterator().next().value()));
                    }
                    hash = skins.get(p.getUUID());
                }
                String held = null;
                if (settings.heldItem()) {
                    var stack = p.getMainHandItem();
                    held = stack.isEmpty() ? "Empty hand" : stack.getItemName().getString();
                }
                players.add(new MapHttp.Player(p.getGameProfile().name(),world,p.getBlockX(),p.getBlockY(),p.getBlockZ(),hash,
                        settings.health() ? p.getHealth() : null, settings.health() ? p.getMaxHealth() : null,
                        settings.armor() ? p.getArmorValue() : null, held));
            }
            var borders = new HashMap<String,MapHttp.Border>();
            for (ServerLevel level : server.getAllLevels()) {
                String id = dimension(level.dimension());
                if (id == null) continue;
                var border = level.getWorldBorder();
                borders.put(id,new MapHttp.Border(border.getMinX(),border.getMinZ(),border.getMaxX(),border.getMaxZ()));
            }
            var overworld = server.overworld();
            String weather = overworld.isThundering() ? "thunder" : overworld.isRaining() ? "rain" : "clear";
            return new MapHttp.State(settings.title(),status(),players,markers,tiles.changes(),
                    Math.floorMod(overworld.getOverworldClockTime(),24000L),weather,borders,settings.publicUrl(),branding,tiles.rendering());
        }
    }

    static boolean shouldThrottle(boolean previous, long averageNanos, int limitMs) {
        return averageNanos >= (limitMs - (previous ? 5 : 0)) * 1_000_000L;
    }
}
