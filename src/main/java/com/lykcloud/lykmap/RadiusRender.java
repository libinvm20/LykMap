package com.lykcloud.lykmap;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.ticks.ProtoChunkTicks;

/** A bounded, lazy circle scan. Never adds a ticket, loads a chunk, or writes world data. */
final class RadiusRender {
    static final int MAX_RADIUS = 2048;
    private final ServerLevel level;
    private final String dimension;
    private final int x, z, radius, minX, maxX, maxZ;
    private int cx, cz, checked, live, saved, skipped, failed;
    private TileStore.Upgrade upgrade;
    private ChunkPos current;
    private CompletableFuture<Optional<CompoundTag>> read;
    private CompletableFuture<TileStore.Sample> decoded;
    private boolean finished;

    RadiusRender(ServerLevel level, int x, int z, int radius) {
        if (radius < 1 || radius > MAX_RADIUS)
            throw new IllegalArgumentException("Radius must be 1 to " + MAX_RADIUS + " blocks");
        this.level = level;
        dimension = LykMap.dimension(level.dimension());
        if (dimension == null) throw new IllegalArgumentException("Unsupported dimension");
        this.x = x;
        this.z = z;
        this.radius = radius;
        minX = cx = Math.floorDiv(x-radius,16);
        maxX = Math.floorDiv(x+radius,16);
        cz = Math.floorDiv(z-radius,16);
        maxZ = Math.floorDiv(z+radius,16);
    }

    // Include a chunk iff at least one block in it lies inside or on the circle.
    static boolean intersects(int x, int z, int radius, int cx, int cz) {
        long dx = x - Math.clamp(x, cx*16, cx*16+15);
        long dz = z - Math.clamp(z, cz*16, cz*16+15);
        return dx*dx + dz*dz <= (long)radius*radius;
    }

    RadiusRender(ServerLevel level, TileStore.Upgrade upgrade) {
        this(level,upgrade.tile().x()*256,upgrade.tile().z()*256,1);
        this.upgrade = upgrade;
    }

    private ChunkPos next() {
        if (upgrade != null) {
            while (checked < upgrade.chunks().length) {
                int index = upgrade.chunks()[checked];
                int a = upgrade.tile().x()*16+(index&15);
                int b = upgrade.tile().z()*16+(index>>4);
                if (ChunkPos.isValid(a,b)) return new ChunkPos(a,b);
                checked++;
            }
            return null;
        }
        while (cz <= maxZ) {
            int a = cx++, b = cz;
            if (cx > maxX) { cx = minX; cz++; }
            if (intersects(x,z,radius,a,b) && ChunkPos.isValid(a,b)) return new ChunkPos(a,b);
        }
        return null;
    }

    String describe() {
        return (upgrade == null ? "radius " + radius + " at " + dimension + " " + x + " " + z
                : "tile upgrade " + upgrade.tile().id())
                + (finished ? " complete" : " in progress") + " | checked " + checked
                + " | live queued " + live + " | saved " + saved + " | skipped " + skipped + " | errors " + failed;
    }

    boolean finished() { return finished; }

    // The caller checks backpressure and TPS. Only one region read or decode is outstanding.
    void tick(TileStore tiles, Consumer<LevelChunk> queueLive) {
        if (finished || !tiles.hasCapacity()) return;
        try {
            if (current == null) {
                current = next();
                if (current == null) {
                    finished = true;
                    LykMap.LOG.info("LykMap {}",describe());
                    return;
                }
            }
            if (read != null && !read.isDone() || decoded != null && !decoded.isDone()) return;
            var source = level.getChunkSource();
            // Prefer current data even if a live chunk arrived during the asynchronous read.
            var chunk = source.getChunkNow(current.x(),current.z());
            if (chunk != null) {
                queueLive.accept(chunk);
                live++;
                advance();
            } else if (decoded != null) {
                var sample = decoded.join();
                if (sample == null) skipped++;
                else if (tiles.offer(sample)) saved++;
                else return;
                advance();
            } else if (read == null) {
                read = source.chunkMap.read(current);
            } else {
                var tag = read.join().orElse(null);
                if (tag == null || tag.getIntOr("DataVersion",-1) != SharedConstants.getCurrentVersion().dataVersion().version()
                        || SerializableChunkData.getChunkStatusFromTag(tag) != ChunkStatus.FULL) {
                    skipped++;
                    advance();
                    return;
                }
                var pos = current;
                var bounds = LevelHeightAccessor.create(level.getMinY(),level.getHeight());
                var factory = level.palettedContainerFactory();
                var world = dimension;
                decoded = tiles.decode(() -> sampleSaved(tag,pos,bounds,factory,world));
                read = null;
            }
        } catch (RuntimeException ex) {
            if (++failed <= 3) LykMap.LOG.warn("Could not map saved chunk {} in {}",current,dimension,ex);
            advance();
        }
    }

    private void advance() {
        checked++;
        current = null;
        read = null;
        decoded = null;
    }

    private static TileStore.Sample sampleSaved(CompoundTag tag, ChunkPos pos, LevelHeightAccessor bounds,
                                                PalettedContainerFactory factory, String dimension) {
        var data = SerializableChunkData.parse(bounds, factory, tag);
        if (data == null || !pos.equals(data.chunkPos()) || data.chunkStatus() != ChunkStatus.FULL) return null;
        // Only copy sections and heightmaps. Never attach entities, POIs, ticks or lighting to a level.
        var sections = new LevelChunkSection[bounds.getSectionsCount()];
        for (var part : data.sectionData()) {
            int index = bounds.getSectionIndexFromSectionY(part.y());
            if (index >= 0 && index < sections.length) sections[index] = part.chunkSection();
        }
        var view = new ProtoChunk(pos, UpgradeData.EMPTY, sections, new ProtoChunkTicks<>(),
                new ProtoChunkTicks<>(), bounds, factory, null);
        view.setPersistedStatus(ChunkStatus.FULL);
        data.heightmaps().forEach(view::setHeightmap);
        return Terrain.sample(view,dimension);
    }
}
