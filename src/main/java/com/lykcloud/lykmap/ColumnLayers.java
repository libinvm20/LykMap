package com.lykcloud.lykmap;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Extra visible surfaces below cutouts. Depth is measured from the top block, in blocks. */
final class ColumnLayers {
    static final int TAG = 0x6c794c53; // lyLS, private PNG ancillary chunk
    static final int MAX_DEPTH = 8, PLANT_DEPTH = 64, MAX_LAYERS = 4;
    private static final int FORMAT = 4;
    private static final int MAX_BYTES = 4*1024*1024;
    // Only the first layer carries the unblended surface tint. The public overview
    // can then blend small ground cover without recoloring its close-up texture.
    record Layer(String state, int color, int kind, int depth, Layer below, int topTint) {
        Layer(String state,int color,int kind,int depth,Layer below) {
            this(state,color,kind,depth,below,0);
        }
    }

    // No reference plane for solid terrain. Share common sequences within each tile.
    private Layer[] columns;
    private final HashMap<Layer,Layer> pool = new HashMap<>();
    final BitSet legacy = new BitSet(256);

    Layer get(int index) { return columns == null ? null : columns[index]; }

    boolean set(int index, Layer value) {
        if (Objects.equals(get(index),value)) return false;
        if (columns == null) columns = new Layer[SurfaceTile.N];
        if (pool.size() >= 4096) pool.clear();
        columns[index] = value == null ? null : pool.computeIfAbsent(value, key -> key);
        return true;
    }

    // Store a sorted sparse list of columns. Repeated names use short dictionary indices.
    byte[] encode() throws IOException {
        var bytes = new ByteArrayOutputStream();
        bytes.write(FORMAT);
        var ids = new HashMap<String,Integer>();
        try (var deflater = new Deflater(Deflater.BEST_SPEED);
             var out = new DataOutputStream(new DeflaterOutputStream(bytes,deflater))) {
            out.write(Arrays.copyOf(legacy.toByteArray(),32));
            if (columns != null) for (int i=0;i<columns.length;i++) {
                if (columns[i]==null) continue;
                out.writeShort(i);
                out.writeInt(columns[i].topTint);
                for (Layer p=columns[i]; p!=null; p=p.below) {
                    Integer id = ids.get(p.state);
                    if (id==null) {
                        if (ids.size()>=8192) throw new IOException("Too many layer states");
                        out.writeShort(ids.size());
                        ids.put(p.state,ids.size());
                        out.writeUTF(p.state);
                    } else out.writeShort(id);
                    out.writeInt(p.color);
                    out.writeByte(p.kind);
                    out.writeByte(p.depth);
                }
                out.writeShort(0xffff);
            }
        }
        return bytes.toByteArray();
    }

    void read(DataInputStream input, int size, String[] states) throws IOException {
        if (size<2 || size>MAX_BYTES) throw new IOException("Invalid layer size");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        if (input.readInt()!=SurfaceTile.crc(TAG,bytes) || bytes[0]<1 || bytes[0]>FORMAT)
            throw new IOException("Invalid layer data");
        var names = new ArrayList<String>();
        try (var zip=new InflaterInputStream(new ByteArrayInputStream(bytes,1,size-1));
             var in=new DataInputStream(zip)) {
            byte[] mask = new byte[32];
            in.readFully(mask);
            legacy.or(BitSet.valueOf(mask));
            // v1 skipped some visible blocks entirely and omitted model selectors. Only
            // mapped chunks are visited. Each replacement sample clears its own flag.
            if (bytes[0]==1) legacy.set(0,256);
            // v2 could use every slot on the same stalk and lose the floor. Mark
            // only affected chunks, retaining outstanding flags across partial saves.
            // v3 also needs the revised cane overview and floors under new cutouts.
            if (bytes[0]==2 || bytes[0]==3) for (int i=0;i<states.length;i++) {
                String key=states[i];
                if ((bytes[0]==2 && Terrain.verticalPlant(key)) || Terrain.needsPlantOrFloor(key)
                        || (key!=null && key.startsWith("minecraft:sugar_cane")))
                    legacy.set(((i>>8)&240) | ((i&255)>>4));
            }
            int previous=-1;
            for (int first; (first=in.read())!=-1; ) {
                int index = first<<8 | in.readUnsignedByte();
                if (index<=previous) throw new IOException("Invalid layer order");
                previous=index;
                int topTint=bytes[0]>=2 ? in.readInt() : 0;
                var layer=readLayer(in,names,0,1,topTint);
                set(index,layer);
                if(bytes[0]<4)for(var p=layer;p!=null;p=p.below())
                    if(Terrain.needsPlantOrFloor(p.state()))legacy.set(((index>>8)&240) | ((index&255)>>4));
            }
        }
    }

    private static Layer readLayer(DataInputStream in, List<String> names, int lastDepth, int count, int topTint) throws IOException {
        int id=in.readUnsignedShort();
        if (id==0xffff) return null;
        if (id>names.size() || id>=8192 || count>=MAX_LAYERS) throw new IOException("Invalid layer index");
        if (id==names.size()) {
            String name=in.readUTF();
            if (name.isEmpty() || name.length()>SurfaceTile.MAX_STATE) throw new IOException("Invalid layer name");
            names.add(name);
        }
        int color=in.readInt(), kind=in.readUnsignedByte(), depth=in.readUnsignedByte();
        if (depth<=lastDepth || depth>PLANT_DEPTH) throw new IOException("Invalid layer depth");
        return new Layer(names.get(id),color,kind,depth,readLayer(in,names,depth,count+1,0),topTint);
    }
}
