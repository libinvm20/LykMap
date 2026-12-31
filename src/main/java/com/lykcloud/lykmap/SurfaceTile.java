package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.zip.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Standard RGBA overview plus private ancillary PNG chunks, written atomically as a unit. */
final class SurfaceTile {
    static final int N = TileStore.SIZE * TileStore.SIZE;
    static final int HEADER = 33; // signature and IHDR
    static final int TAG = 0x6c794d44; // lyMD, private, unsafe to copy after editing
    static final int BLOCKS = 0x6c794253; // lyBS, optional block-state palette
    static final int MAX_STATE = 192; // 26.4.1 bookshelves need room for six occupied-slot properties.
    private static final int MAX_NAMES = 2047, MAX_BLOCK_BYTES = 2*N + MAX_NAMES*(MAX_STATE+1) + 1024;
    final ColumnLayers layers = new ColumnLayers();
    final BufferedImage image;
    final String[] states = new String[N];
    // Separate 256x256 planes compress well. Material zero means no survey data (legacy tile).
    final byte[] data = new byte[3*N];

    SurfaceTile(Path file) throws IOException {
        image = new BufferedImage(TileStore.SIZE, TileStore.SIZE, BufferedImage.TYPE_INT_ARGB);
        if (!Files.isRegularFile(file)) return;
        var old = ImageIO.read(file.toFile());
        if (old == null || old.getWidth() != TileStore.SIZE || old.getHeight() != TileStore.SIZE)
            throw new IOException("Invalid tile " + file);
        int[] pixels = old.getRGB(0,0,TileStore.SIZE,TileStore.SIZE,null,0,TileStore.SIZE);
        image.setRGB(0,0,TileStore.SIZE,TileStore.SIZE,pixels,0,TileStore.SIZE);
        try (var in = new DataInputStream(Files.newInputStream(file))) {
            in.skipNBytes(HEADER);
            int size = in.readInt();
            if (in.readInt() != TAG) return;
            if (size < 2 || size > data.length+1024) throw new IOException("Invalid surface size");
            byte[] payload = new byte[size];
            in.readFully(payload);
            if (in.readInt() != crc(TAG,payload)) throw new IOException("Invalid surface checksum");
            if (payload[0] != 1) throw new IOException("Unknown surface format");
            try (var zip = new InflaterInputStream(new ByteArrayInputStream(payload,1,size-1))) {
                if (zip.readNBytes(data,0,data.length) != data.length || zip.read() != -1)
                    throw new IOException("Invalid surface planes");
            }
            int blockSize = in.readInt();
            boolean found = in.readInt() == BLOCKS;
            if (found) {
                readBlocks(in,blockSize);
                blockSize=in.readInt();
                if (in.readInt()==ColumnLayers.TAG) {
                    layers.read(in,blockSize,states);
                    return;
                }
            }
            // Old surveys may have skipped glass or recorded a fence without its connections.
            if (found) layers.legacy.set(0,256);
        }
    }

    // Serve plain images only. Never send our material, height or state records over HTTP.
    static byte[] overview(Path file) throws IOException {
        // Layer metadata can dwarf the visible image. Skip it without copying it for every viewer.
        try (var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)));
             var bytes=new ByteArrayOutputStream();
             var out=new DataOutputStream(bytes)) {
            out.write(in.readNBytes(HEADER));
            while(true) {
                int size=in.readInt(),tag=in.readInt();
                if (size<0 || size>4*1024*1024)throw new IOException("Invalid tile chunk");
                if (tag==TAG || tag==BLOCKS || tag==ColumnLayers.TAG) {
                    in.skipNBytes(size+4L);
                    continue;
                }
                if (bytes.size()+size+12>1_048_576)throw new IOException("Oversized overview");
                out.writeInt(size);
                out.writeInt(tag);
                out.write(in.readNBytes(size));
                out.writeInt(in.readInt());
                if (tag==0x49454e44) return bytes.toByteArray(); // IEND
            }
        }
    }

    // Two little-endian index planes, followed by a UTF-8 dictionary. Zero means unknown.
    private void readBlocks(DataInputStream in, int size) throws IOException {
        if (size < 2 || size > MAX_BLOCK_BYTES) throw new IOException("Invalid palette size");
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        if (in.readInt() != crc(BLOCKS,bytes) || bytes[0] != 1) throw new IOException("Invalid palette");
        try (var zip = new InflaterInputStream(new ByteArrayInputStream(bytes,1,size-1))) {
            var decoded = zip.readNBytes(MAX_BLOCK_BYTES+1);
            if (decoded.length <= 2*N || decoded.length > MAX_BLOCK_BYTES)
                throw new IOException("Invalid block planes");
            String[] names = new String(decoded,2*N,decoded.length-2*N,StandardCharsets.UTF_8).split("\n",MAX_NAMES+1);
            if (names.length > MAX_NAMES) throw new IOException("Oversized block palette");
            for (String name : names)
                if (name.isEmpty() || name.length() > MAX_STATE) throw new IOException("Invalid block name");
            for (int i=0; i<N; i++) {
                int id = (decoded[i]&255) | ((decoded[N+i]&255)<<8);
                if (id > names.length) throw new IOException("Invalid block index");
                if (id > 0) states[i] = names[id-1];
            }
        }
    }

    // Only re-survey already mapped chunks. A single tile can contain several format generations.
    int[] missing(int focus) {
        var missing = new java.util.BitSet(256);
        for (int i=0;i<N;i++) {
            int chunk=((i>>8)&240) | ((i&255)>>4);
            if (missing.get(chunk)) continue;
            if (states[i]==null || layers.legacy.get(chunk)) {
                if ((image.getRGB(i&255,i>>8) >>> 24)!=0) missing.set(chunk);
                continue;
            }
            if (BlockTextures.legacyCandle(states[i])) missing.set(chunk);
            for (var layer=layers.get(i);layer!=null;layer=layer.below()) {
                if (BlockTextures.legacyCandle(layer.state())) {
                    missing.set(chunk);
                    break;
                }
            }
        }
        return missing.stream().boxed().sorted(java.util.Comparator.comparingInt(index -> {
            int dx = (index&15) - (focus&15), dz = (index>>4) - (focus>>4);
            return dx*dx + dz*dz;
        })).mapToInt(Integer::intValue).toArray();
    }

    private byte[] blockData() throws IOException {
        var palette = new LinkedHashMap<String,Integer>();
        byte[] indices = new byte[2*N];
        for (int i=0; i<N; i++) {
            String key = states[i];
            if (key == null) continue;
            Integer id = palette.get(key);
            if (id == null) {
                if (palette.size() >= MAX_NAMES) continue;
                id = palette.size()+1;
                palette.put(key,id);
            }
            indices[i] = id.byteValue();
            indices[i+N] = (byte)(id >>> 8);
        }
        if (palette.isEmpty()) return null;
        return compress(indices,String.join("\n",palette.keySet()).getBytes(StandardCharsets.UTF_8));
    }

    boolean set(int x, int z, int color, byte material, short height, String state) {
        int i = z * TileStore.SIZE + x;
        byte lo = (byte)height, hi = (byte)(height >> 8);
        if (image.getRGB(x,z) == color && data[i] == material && data[N+i] == lo && data[2*N+i] == hi
                && Objects.equals(states[i],state))
            return false;
        image.setRGB(x,z,color);
        states[i] = state;
        data[i] = material;
        data[N+i] = lo;
        data[2*N+i] = hi;
        return true;
    }

    static int crc(int tag, byte[] payload) {
        var crc = new CRC32();
        for (int shift = 24; shift >= 0; shift -= 8) crc.update(tag >>> shift);
        crc.update(payload);
        return (int)crc.getValue();
    }

    private static byte[] compress(byte[]... planes) throws IOException {
        var bytes = new ByteArrayOutputStream();
        bytes.write(1);
        try (var deflater = new Deflater(Deflater.BEST_SPEED);
             var zip = new DeflaterOutputStream(bytes,deflater)) {
            for (var plane : planes) zip.write(plane);
        }
        return bytes.toByteArray();
    }

    private static void chunk(DataOutputStream out, int tag, byte[] payload) throws IOException {
        if (payload == null) return;
        out.writeInt(payload.length);
        out.writeInt(tag);
        out.write(payload);
        out.writeInt(crc(tag,payload));
    }

    void save(Path temp) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var png = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(image, "png", png)) throw new IOException("No PNG encoder");
        }
        byte[] overview = bytes.toByteArray();
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
            out.write(overview,0,HEADER);
            chunk(out,TAG,compress(data));
            var blocks=blockData();
            chunk(out,BLOCKS,blocks);
            if (blocks!=null) chunk(out,ColumnLayers.TAG,layers.encode());
            out.write(overview,HEADER,overview.length-HEADER);
        }
    }
}
