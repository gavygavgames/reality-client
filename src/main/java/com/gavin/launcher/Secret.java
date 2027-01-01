package com.gavin.launcher;

import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static java.lang.foreign.ValueLayout.*;

/**
 * Locks saved sign-ins with Windows' own encryption (DPAPI), so a copy of launcher.json is useless on another PC or
 * for another Windows user. In the file a locked one starts with {@value #MARK}.
 */
final class Secret {
    private Secret() { }

    static final String MARK = "dpapi:";
    private static final int NO_WINDOWS_PROMPT = 1;

    /** The locked text, or the text itself when Windows can't lock it: a sign-in that can't be opened again is never saved. */
    static String lock(String text) {
        if (text == null || text.isEmpty() || text.startsWith(MARK)) return text;
        try {
            String locked = MARK + Base64.getEncoder().encodeToString(crypt("CryptProtectData", text.getBytes(StandardCharsets.UTF_8)));
            if (text.equals(open(locked))) return locked;
        } catch (Throwable notWindows) { }
        return text;
    }

    /** The text behind a locked one. Stays locked when it's from another PC or Windows user; then you have to sign in again. */
    static String open(String saved) {
        if (saved == null || !saved.startsWith(MARK)) return saved;
        try {
            return new String(crypt("CryptUnprotectData", Base64.getDecoder().decode(saved.substring(MARK.length()))), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            System.out.println("(a saved sign-in can't be opened here: " + e.getMessage() + ")");
            return saved;
        }
    }

    /** Both Windows calls look the same. Their data is a length (4 bytes, 4 unused) and an address. */
    private static byte[] crypt(String call, byte[] in) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            MethodHandle crypt = linker.downcallHandle(SymbolLookup.libraryLookup("crypt32", arena).find(call).orElseThrow(),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
            MethodHandle free = linker.downcallHandle(SymbolLookup.libraryLookup("kernel32", arena).find("LocalFree").orElseThrow(),
                    FunctionDescriptor.of(ADDRESS, ADDRESS));
            MemorySegment from = arena.allocate(16, 8), to = arena.allocate(16, 8), none = MemorySegment.NULL;
            from.set(JAVA_INT, 0, in.length);
            from.set(ADDRESS, 8, arena.allocateFrom(JAVA_BYTE, in));
            if ((int) crypt.invokeExact(from, none, none, none, none, NO_WINDOWS_PROMPT, to) == 0) throw new IOException("Windows said no");
            MemorySegment out = to.get(ADDRESS, 8);
            byte[] result = out.reinterpret(to.get(JAVA_INT, 0)).toArray(JAVA_BYTE);
            MemorySegment ignored = (MemorySegment) free.invokeExact(out);
            return result;
        }
    }

    /** Locks a field when it's saved and opens it when it's read. */
    static final class Adapter extends TypeAdapter<String> {
        @Override public void write(JsonWriter out, String value) throws IOException { out.value(lock(value)); }

        @Override public String read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) { in.nextNull(); return null; }
            return open(in.nextString());
        }
    }
}
