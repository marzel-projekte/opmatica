package com.icecheat.opmatica.client.together;

import com.google.gson.JsonElement;

import java.util.Locale;

/** What somebody may do in a room. */
public enum Role {
    /** Builds and decides about the others. */
    OWNER,
    BUILDER,
    /** Looks around like in adventure mode, but can fly. Doors, levers and buttons work. */
    GUEST;

    /** Whatever a newer server says, it does not allow more than looking. */
    static Role read(JsonElement json) {
        try {
            return valueOf(json.getAsString().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return GUEST;
        }
    }

    public boolean mayBuild() { return this != GUEST; }
}
