package com.gavin.launcher;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Reads Minecraft's NBT files (like level.dat) into maps, lists, numbers and texts. */
final class Nbt {
    private Nbt() { }

    @SuppressWarnings("unchecked")
    static Map<String, Object> read(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readByte() != 10) throw new IOException("not an NBT file");
            in.readUTF();
            return (Map<String, Object>) value(in, 10, 0);
        }
    }

    private static Object value(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 512) throw new IOException("nested too deep");
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> { in.skipNBytes(in.readInt()); yield "bytes"; }
            case 8 -> in.readUTF();
            case 9 -> {
                int of = in.readByte(), n = in.readInt();
                List<Object> list = new ArrayList<>();
                for (int i = 0; i < n; i++) list.add(value(in, of, depth + 1));
                yield list;
            }
            case 10 -> {
                Map<String, Object> map = new LinkedHashMap<>();
                for (int t; (t = in.readByte()) != 0; ) { String name = in.readUTF(); map.put(name, value(in, t, depth + 1)); }
                yield map;
            }
            case 11 -> { in.skipNBytes(in.readInt() * 4L); yield "ints"; }
            case 12 -> { in.skipNBytes(in.readInt() * 8L); yield "longs"; }
            default -> throw new IOException("unknown NBT type " + type);
        };
    }
}
