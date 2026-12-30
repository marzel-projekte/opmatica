package com.icecheat.opmatica.client.library;

import java.util.Locale;

/** File formats that Litematica can load. */
public enum SchematicFormat {
    LITEMATIC(".litematic", "Litematica"),
    SPONGE(".schem", "Sponge / WorldEdit"),
    STRUCTURE(".nbt", "Minecraft"),
    /** Numeric block ids from before 1.13. Can be shown, but only Litematica converts them completely. */
    LEGACY(".schematic", "MCEdit");

    public final String extension;
    public final String label;

    SchematicFormat(String extension, String label) {
        this.extension = extension;
        this.label = label;
    }

    /** Returns null for files that are not schematics. */
    public static SchematicFormat of(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (SchematicFormat format : values()) {
            if (lower.endsWith(format.extension)) return format;
        }
        return null;
    }
}
