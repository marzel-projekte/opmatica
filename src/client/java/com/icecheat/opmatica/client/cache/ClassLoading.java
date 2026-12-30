package com.icecheat.opmatica.client.cache;

/**
 * Loads classes before they are needed. With many mods that takes much longer than using them, and the game would stand still
 * when hundreds of them come at once.
 */
public final class ClassLoading {
    /** Loads these classes, the ones inside of them, and everything that their fields and methods mention. Not for the main thread. */
    public static void load(Class<?>... wanted) {
        for (Class<?> next : wanted) {
            try {
                next.getDeclaredFields();
                next.getDeclaredConstructors();
                next.getDeclaredMethods();
                load(next.getDeclaredClasses());
            } catch (LinkageError e) {
                // Another mod may be missing. Whoever needs the class gets the same error again.
            }
        }
    }

    private ClassLoading() {}
}
