package com.lykcloud.lykmap;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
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
    record Sample(String dimension, int cx, int cz, int[] colors, short[] heights, byte[] materials, String[] states,
                  ColumnLayers.Layer[] below) {
        Sample(String dimension,int cx,int cz,int[] colors,short[] heights,byte[] materials,String[] states) {
            this(dimension,cx,cz,colors,heights,materials,states,null);
        }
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
        details = new DetailCache(root.resolveSibling("rendered"));
        for (String world : Settings.WORLDS) Files.createDirectories(root.resolve(world));
        worker = Thread.ofPlatform().daemon().name("LykMap-tiles").start(this::run);
    }

    record Rendering(String status,int max,boolean levels,String version) {}
    private record Style(DefaultPack pack,Settings.Render options) {}
    private volatile Style style;
    private volatile boolean hold;
    private final DetailCache details;
    private final Map<DetailRenderer.Key,CompletableFuture<byte[]>> requests = new HashMap<>();
    final AtomicLong renders = new AtomicLong(), hits = new AtomicLong();

    void configure(DefaultPack pack,Settings.Render options) {
        style=new Style(pack,options);
        queue.offer(()->details.limit(options.maxTileCacheMB()*1024L*1024L));
    }
    void hold(boolean value) { hold=value; }
    long detailBytes() { return details.bytes(); }
    Rendering rendering() {
        Style current=style;
        if(current==null || current.pack==null) return new Rendering("off",1,false,"");
        var textures=current.pack.textures();
        var config=current.options;
        return new Rendering(current.pack.status(),textures==null?1:config.pixelsPerBlock(),config.generateZoomLevels(),
                textures==null?"":textures.version.substring(0,16)+"-"+config.pixelStyle());
    }

    // A null result asks the viewer to retry. An empty PNG result denotes unmapped terrain.
    // Share a single future across viewers and reserve most of the queue for live updates.
    synchronized CompletableFuture<byte[]> detail(DetailRenderer.Key key) {
        var current=style;
        if (!running || current==null || current.pack==null || key.q()>current.options.pixelsPerBlock()
                || (!current.options.generateZoomLevels() && key.q()!=current.options.pixelsPerBlock()))
            return CompletableFuture.completedFuture(new byte[0]);
        var pack=current.pack.textures();
        if(pack==null) return CompletableFuture.completedFuture(null);
        var existing=requests.get(key);
        // A completed future may still be waiting for its finally block. A new
        // chunk sample can already be queued in front of this request.
        if(existing!=null && !existing.isDone())return existing;
        var promise=new CompletableFuture<byte[]>();
        if(requests.size()>=12 || queue.remainingCapacity()<48) return CompletableFuture.completedFuture(null);
        requests.put(key,promise);
        if(!queue.offer(()->{
            try {
                byte[] result=style==current && running ? render(key,pack,current.options) : null;
                promise.complete(style==current?result:null);
            } catch(Exception e) {
                promise.completeExceptionally(e);
                warn(e);
            } finally {
                synchronized(this){requests.remove(key,promise);}
            }
        })) {
            requests.remove(key);
            promise.complete(null);
        }
        return promise;
    }

    private byte[] render(DetailRenderer.Key key,BlockTextures pack,Settings.Render options) throws IOException {
        var job=new DetailRenderer(key,k->surface(k,false),pack,options);
        if(job.empty)return new byte[0];
        boolean canCache=true;
        try {
            details.limit(options.maxTileCacheMB()*1024L*1024L);
            var png=details.read(job.filename);
            if(png!=null) {hits.incrementAndGet();return png;}
        } catch(IOException ex) {canCache=false;warn(ex);}
        if(hold)return null;
        byte[] result=job.png();
        renders.incrementAndGet();
        if(canCache)try { details.write(job.filename,result); } catch(IOException ex) {warn(ex);}
        return result;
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

    private SurfaceTile surface(Key key,boolean create) throws IOException {
        SurfaceTile image = cache.get(key);
        if (image == null) {
            if (!create && !Files.isRegularFile(key.path(root),LinkOption.NOFOLLOW_LINKS)) return null;
            if (cache.size() >= 32) {
                Key eldest = cache.firstEntry().getKey();
                if (dirty.contains(eldest)) save(eldest);
                cache.remove(eldest);
            }
            image = new SurfaceTile(key.path(root));
            cache.put(key, image);
        }
        return image;
    }

    private void merge(Sample sample) throws IOException {
        Key key = sample.tile();
        SurfaceTile image = surface(key,true);
        int ox = Math.floorMod(sample.cx(),16)*16, oz = Math.floorMod(sample.cz(),16)*16;
        int slot=oz+(ox>>4);
        if (image.layers.legacy.get(slot)) {
            image.layers.legacy.clear(slot);
            dirty.add(key);
        }
        for (int i=0; i<256; i++) {
            int x = ox + i%16, z = oz + i/16;
            boolean changed=image.set(x,z,shade(sample,i),sample.materials[i],sample.heights[i],sample.states[i]);
            if (image.layers.set(z*SIZE+x, sample.below==null ? null : sample.below[i]) || changed) dirty.add(key);
        }
    }

    private static int groundHeight(Sample s,int i) {
        var below=s.below==null ? null : s.below[i];
        return s.heights[i] - (below!=null && s.materials[i]!=3 ? below.depth() : 0);
    }

    static int shade(Sample s, int i) {
        int c = s.colors[i];
        if (c == 0) return 0;
        var below=s.below==null ? null : s.below[i];
        if (below!=null && below.topTint()!=0) {
            String state=s.states[i];
            if (s.materials[i]==1 && Terrain.verticalPlant(state)) {
                int coverage=state.startsWith("minecraft:sugar_cane") || state.contains(",leaves=large") ? 55 : state.contains(",leaves=small") ? 27 : 8;
                c=Terrain.blend(below.color(),c,coverage);
            }
            if (state!=null && (s.materials[i]==22 || state.contains(",flower_amount="))) {
                // Approximate scatter coverage at one pixel per block. The detail
                // renderer instead composites the exact model and alpha mask.
                int n=state.indexOf("_amount=");
                int count=n>=0 && n+8<state.length() ? Math.clamp(state.charAt(n+8)-'0',1,4) : 1;
                int coverage=s.materials[i]==22 ? count*11 : count*9;
                c=Terrain.blend(below.color(),c,coverage);
            }
        }
        int h=groundHeight(s,i);
        int dx = i%16 > 0 ? h-groundHeight(s,i-1) : groundHeight(s,i+1)-h;
        int dz = i >= 16 ? h-groundHeight(s,i-16) : groundHeight(s,i+16)-h;
        int light = 255 + Math.clamp(dx*10 + dz*19, -63, 40);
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
