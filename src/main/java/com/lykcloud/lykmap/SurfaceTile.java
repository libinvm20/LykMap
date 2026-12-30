package com.lykcloud.lykmap;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Standard RGBA overview plus one private ancillary PNG chunk, written atomically as a unit. */
final class SurfaceTile {
    static final int N = TileStore.SIZE * TileStore.SIZE;
    static final int HEADER = 33; // signature and IHDR
    static final int TAG = 0x6c794d44; // lyMD, private, unsafe to copy after editing
    final BufferedImage image;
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
            if (in.readInt() != crc(payload)) throw new IOException("Invalid surface checksum");
            if (payload[0] != 1) throw new IOException("Unknown surface format");
            try (var zip = new InflaterInputStream(new ByteArrayInputStream(payload,1,size-1))) {
                if (zip.readNBytes(data,0,data.length) != data.length || zip.read() != -1)
                    throw new IOException("Invalid surface planes");
            }
        }
    }

    boolean set(int x, int z, int color, byte material, short height) {
        int i = z * TileStore.SIZE + x;
        byte lo = (byte)height, hi = (byte)(height >> 8);
        if (image.getRGB(x,z) == color && data[i] == material && data[N+i] == lo && data[2*N+i] == hi)
            return false;
        image.setRGB(x,z,color);
        data[i] = material;
        data[N+i] = lo;
        data[2*N+i] = hi;
        return true;
    }

    private static int crc(byte[] payload) {
        var crc = new CRC32();
        for (int shift = 24; shift >= 0; shift -= 8) crc.update(TAG >>> shift);
        crc.update(payload);
        return (int)crc.getValue();
    }

    void save(Path temp) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var png = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(image, "png", png)) throw new IOException("No PNG encoder");
        }
        byte[] overview = bytes.toByteArray();
        bytes.reset();
        bytes.write(1); // format version
        try (var deflater = new Deflater(Deflater.BEST_SPEED);
             var zip = new DeflaterOutputStream(bytes,deflater)) {
            zip.write(data);
        }
        byte[] payload = bytes.toByteArray();
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
            out.write(overview,0,HEADER);
            out.writeInt(payload.length);
            out.writeInt(TAG);
            out.write(payload);
            out.writeInt(crc(payload));
            out.write(overview,HEADER,overview.length-HEADER);
        }
    }
}
