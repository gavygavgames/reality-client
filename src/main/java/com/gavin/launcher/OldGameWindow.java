package com.gavin.launcher;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.*;

/**
 * Minecraft before 1.13 (LWJGL 2) loses its window but keeps running when it gets the normal Windows close message.
 * It only closes and saves with the one its own X button sends.
 */
final class OldGameWindow {
    private OldGameWindow() { }

    private static final int WM_SYSCOMMAND = 0x0112;
    private static final long SC_CLOSE = 0xF060;

    /** Presses the X of this process's old-Minecraft window. Returns whether it has one. */
    static boolean pressX(long pid) {
        boolean pressed = false;
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32", arena);
            MethodHandle find = linker.downcallHandle(user32.find("FindWindowExW").orElseThrow(),
                    FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
            MethodHandle owner = linker.downcallHandle(user32.find("GetWindowThreadProcessId").orElseThrow(),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
            MethodHandle post = linker.downcallHandle(user32.find("PostMessageW").orElseThrow(),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG));
            MemorySegment name = arena.allocateFrom("LWJGL", StandardCharsets.UTF_16LE), found = arena.allocate(JAVA_INT);
            MemorySegment window = MemorySegment.NULL;
            while ((window = (MemorySegment) find.invokeExact(MemorySegment.NULL, window, name, MemorySegment.NULL)).address() != 0) {
                int thread = (int) owner.invokeExact(window, found);
                if (found.get(JAVA_INT, 0) == (int) pid) pressed |= (int) post.invokeExact(window, WM_SYSCOMMAND, SC_CLOSE, 0L) != 0;
            }
        } catch (Throwable e) {
            System.out.println("  (couldn't ask the old game window to close: " + e + ")");
        }
        return pressed;
    }
}
