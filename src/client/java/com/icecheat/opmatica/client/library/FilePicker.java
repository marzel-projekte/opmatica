package com.icecheat.opmatica.client.library;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Platform;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Opens the file dialog of the operating system. */
public final class FilePicker {
    private static boolean open;

    /** Calls {@code chosen} on the main thread unless the player cancels. Only one dialog is open at a time. */
    public static void pick(String title, List<String> patterns, String description, boolean several, Consumer<List<Path>> chosen) {
        if (open) return;
        open = true;
        MinecraftClient client = MinecraftClient.getInstance();
        Runnable dialog = () -> {
            List<Path> files = new ArrayList<>();
            try {
                String result = show(title, patterns, description, several);
                if (result != null) {
                    for (String file : result.split("\\|")) files.add(Path.of(file));
                }
            } catch (RuntimeException | LinkageError ignored) {
                // Without a dialog program the files can still be dropped onto the window.
            } finally {
                client.execute(() -> {
                    open = false;
                    if (!files.isEmpty()) chosen.accept(files);
                });
            }
        };
        if (Platform.get() == Platform.MACOSX) {
            // macOS allows dialogs on the main thread only.
            client.send(dialog);
        } else {
            Thread thread = new Thread(dialog, "OPMatica file dialog");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private static String show(String title, List<String> patterns, String description, boolean several) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(patterns.size());
            for (String pattern : patterns) filters.put(stack.UTF8(pattern));
            filters.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(title, null, filters, description, several);
        }
    }

    private FilePicker() {}
}
