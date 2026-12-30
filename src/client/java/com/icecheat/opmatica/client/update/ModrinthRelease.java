package com.icecheat.opmatica.client.update;

/** A file on Modrinth that belongs into the mods folder. */
record ModrinthRelease(String fileName, String url, String sha512, long size) {}
