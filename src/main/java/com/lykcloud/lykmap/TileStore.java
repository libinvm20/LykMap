package com.lykcloud.lykmap;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The worker owns all mutable images. Only closed, complete PNGs are visible to HTTP readers. */
final class TileStore implements AutoCloseable {
    static final int SIZE = 256;
    private static final Logger LOG = LoggerFactory.getLogger("LykMap");
    record Key(String dimension, int x, int z) {
        String id() { return dimension + "/" + x + "/" + z; }
        Path path(Path root) { return root.resolve(dimension).resolve(x + "_" + z + ".png"); }
    }
    record Sample(String dimension, int cx, int cz, int[] colors, short[] heights, byte[] materials, String[] states) {
        Key tile() { return new Key(dimension, Math.floorDiv(cx,16), Math.floorDiv(cz,16)); }
    }
    record Upgrade(Key tile, int[] chunks) {}
    private final ArrayBlockingQueue<Upgrade> upgrades = new ArrayBlockingQueue<>(8);
    private final LinkedHashSet<Key> inspected = new LinkedHashSet<>();

    // Called only for published files. Bound both work and deduplication state on a busy public map.
    synchronized void inspect(Key key, int focus) {
        if (!running || inspected.contains(key) || queue.remainingCapacity() < 112 || upgrades.remainingCapacity()==0) return;
        if (queue.offer(() -> {
            var tile = cache.get(key);
            if (tile == null) tile = new SurfaceTile(key.path(root));
            int[] missing = tile.missing(focus);
            if (missing.length > 0 && !upgrades.offer(new Upgrade(key,missing))) {
                synchronized (this) { inspected.remove(key); }
            }
        })) {
            inspected.add(key);
            if (inspected.size() > 512) inspected.removeFirst();
        }
    }
    Upgrade nextUpgrade() { return upgrades.poll(); }
    record Changes(long revision, List<String> tiles) {}

    @FunctionalInterface private interface Work { void run() throws IOException; }
    private final ArrayBlockingQueue<Work> queue = new ArrayBlockingQueue<>(128);
    private final LinkedHashMap<Key,SurfaceTile> cache = new LinkedHashMap<>(32, 0.75f, true);
    private final Set<Key> dirty = new LinkedHashSet<>();
    private final Set<String> changed = new LinkedHashSet<>();
    private final Path root;
    private final Thread worker;
    private volatile boolean running = true;
    private long revision;
    private long nextWarning;
    final AtomicLong writes = new AtomicLong(), errors = new AtomicLong();

    TileStore(Path root) throws IOException {
        this.root = root;
        for (String world : Settings.WORLDS) Files.createDirectories(root.resolve(world));
        worker = Thread.ofPlatform().daemon().name("LykMap-tiles").start(this::run);
    }

    boolean hasCapacity() { return running && queue.remainingCapacity() > 0; }
    boolean offer(Sample sample) { return running && queue.offer(() -> merge(sample)); }
    // Decode one detached saved chunk on the same worker that encodes PNGs.
    java.util.concurrent.CompletableFuture<Sample> decode(java.util.function.Supplier<Sample> job) {
        return java.util.concurrent.CompletableFuture.supplyAsync(job, command -> queue.add(command::run));
    }
    int backlog() { return queue.size(); }

    private synchronized void markChanged(Key key) {
        if (changed.size() >= 256) { changed.clear(); changed.add("*"); }
        if (!changed.contains("*")) changed.add(key.id());
    }
    synchronized Changes changes() {
        if (!changed.isEmpty()) revision++;
        var result = new Changes(revision, List.copyOf(changed));
        changed.clear();
        return result;
    }

    private void run() {
        long deadline = System.nanoTime() + 750_000_000L;
        while (running || !queue.isEmpty()) {
            try {
                Work work = queue.poll(200, TimeUnit.MILLISECONDS);
                if (work != null) work.run();
            } catch (InterruptedException ignored) {
                // Finish the queued work before closing.
            } catch (Exception ex) { warn(ex); }
            if (System.nanoTime() >= deadline) {
                flush();
                deadline = System.nanoTime() + 750_000_000L;
            }
        }
        flush();
    }

    private void warn(Exception ex) {
        errors.incrementAndGet();
        if (System.currentTimeMillis() > nextWarning) {
            nextWarning = System.currentTimeMillis() + 30_000;
            LOG.warn("Could not process a map tile. Check disk space and permissions.", ex);
        }
    }

    private void merge(Sample sample) throws IOException {
        Key key = sample.tile();
        SurfaceTile image = cache.get(key);
        if (image == null) {
            if (cache.size() >= 32) {
                Key eldest = cache.firstEntry().getKey();
                if (dirty.contains(eldest)) save(eldest);
                cache.remove(eldest);
            }
            image = new SurfaceTile(key.path(root));
            cache.put(key, image);
        }
        int ox = Math.floorMod(sample.cx(),16)*16, oz = Math.floorMod(sample.cz(),16)*16;
        for (int i=0; i<256; i++) {
            int x = ox + i%16, z = oz + i/16;
            if (image.set(x,z,shade(sample,i),sample.materials[i],sample.heights[i],sample.states[i])) dirty.add(key);
        }
    }

    static int shade(Sample s, int i) {
        int c = s.colors[i];
        if (c == 0) return 0;
        short[] h = s.heights;
        int dx = i%16 > 0 ? h[i]-h[i-1] : h[i+1]-h[i];
        int dz = i >= 16 ? h[i]-h[i-16] : h[i+16]-h[i];
        int light = 243 + Math.clamp(dx*10 + dz*19, -63, 40);
        int r = Math.min(255, ((c>>16)&255)*light/255);
        int g = Math.min(255, ((c>>8)&255)*light/255);
        int b = Math.min(255, (c&255)*light/255);
        return 0xff000000 | r<<16 | g<<8 | b;
    }

    private void flush() {
        for (Key key : List.copyOf(dirty)) {
            try { save(key); }
            catch (Exception ex) { warn(ex); }
        }
    }

    private void save(Key key) throws IOException {
        Path file = key.path(root);
        Path temp = Files.createTempFile(file.getParent(), ".lykmap-", ".tmp");
        try {
            cache.get(key).save(temp);
            try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty.remove(key);
            writes.incrementAndGet();
            markChanged(key);
        } finally { Files.deleteIfExists(temp); }
    }

    @Override public void close() {
        running = false;
        try { worker.join(5000); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        if (worker.isAlive()) LOG.warn("Still finishing queued tiles after five seconds");
    }
}
