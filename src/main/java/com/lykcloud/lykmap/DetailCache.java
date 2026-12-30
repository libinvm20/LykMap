package com.lykcloud.lykmap;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Content-addressed PNGs. Only the tile worker touches the index or prunes files. */
final class DetailCache {
    private static final int MAX_FILES=32768;
    private final Path folder;
    private final LinkedHashMap<String,Long> sizes=new LinkedHashMap<>(64,.75f,true);
    private long limit=-1;
    private volatile long bytes;

    DetailCache(Path folder) { this.folder=folder; }
    long bytes() { return bytes; }

    void limit(long value) throws IOException {
        if (limit==value) return;
        if (limit<0) {
            if (value==0 && Files.notExists(folder)) { limit=0;return; }
            Files.createDirectories(folder);
            // Recover after a restart. Only files owned by this renderer can be evicted.
            try (var files=Files.newDirectoryStream(folder,"*.png")) {
                for (Path file:files) {
                    String name=file.getFileName().toString();
                    if(!name.matches("[a-f0-9]{64}\\.png") || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) continue;
                    long length=Files.size(file);
                    if (length<=0 || length>512*1024 || sizes.size()>=MAX_FILES || bytes+length>value) {
                        Files.deleteIfExists(file);
                        continue;
                    }
                    Long before=sizes.put(name,length);
                    bytes+=length-(before==null?0:before);
                }
            }
        }
        if (value>0) Files.createDirectories(folder);
        trim(value,MAX_FILES);
        limit=value;
    }

    private void trim(long cap,int count) throws IOException {
        while (bytes>cap || sizes.size()>count) {
            var oldest=sizes.firstEntry();
            Files.deleteIfExists(folder.resolve(oldest.getKey()));
            bytes-=oldest.getValue();
            sizes.pollFirstEntry();
        }
    }

    byte[] read(String name) throws IOException {
        Long length=sizes.get(name);
        if (length==null) return null;
        Path file=folder.resolve(name);
        if (Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && Files.size(file)==length) {
            try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                byte[] data=in.readNBytes(length.intValue());
                if (data.length==length && data.length>=8 && java.nio.ByteBuffer.wrap(data).getLong()==0x89504e470d0a1a0aL)
                    return data;
            } catch(NoSuchFileException ignored) {}
        }
        bytes-=sizes.remove(name);
        return null;
    }

    void write(String name,byte[] data) throws IOException {
        if (data.length>limit || sizes.containsKey(name))return;
        trim(limit-data.length,MAX_FILES-1);
        var temp=Files.createTempFile(folder,".render-",".tmp");
        try {
            Files.write(temp,data);
            Files.move(temp,folder.resolve(name),StandardCopyOption.REPLACE_EXISTING);
            sizes.put(name,(long)data.length);
            bytes+=data.length;
        } finally { Files.deleteIfExists(temp); }
    }
}
