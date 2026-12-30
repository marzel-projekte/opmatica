package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.VersionGap;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Tells the player what is missing in a schematic from another version of Minecraft. */
final class VersionWarning {
    private static final int MAX_NAMES = 6;

    static void show(Overlay overlay, String title, VersionGap gap) {
        if (!gap.isMissing()) {
            if (gap.newer()) overlay.notice(Ui.t("version.complete"), false);
            return;
        }
        overlay.show(dialog(title, gap, Ui.t("version.ok"), null, () -> {}));
    }

    /** Asks whether the player wants to go on although something is missing. */
    static void ask(Overlay overlay, String title, VersionGap gap, String confirm, Runnable action) {
        overlay.show(dialog(title, gap, confirm, Ui.t("dialog.cancel"), action));
    }

    private static Overlay.Dialog dialog(String title, VersionGap gap, String confirm, String cancel, Runnable action) {
        List<String> parts = new ArrayList<>();
        parts.add(Ui.t(gap.newer() ? "version.newer" : "version.other", title));
        if (!gap.blocks().isEmpty()) parts.add(Ui.t("version.blocks", names(gap.blocks(), false)));
        if (!gap.entities().isEmpty()) parts.add(Ui.t("version.entities", names(gap.entities(), true)));
        if (!gap.items().isEmpty()) parts.add(Ui.t("version.items", names(gap.items(), true)));
        return new Overlay.Dialog(Ui.t("version.title"), String.join("\n\n", parts), confirm, false, null, null, cancel, ignored -> {
            action.run();
            return null;
        });
    }

    private static String names(Map<String, Integer> missing, boolean counted) {
        List<String> names = new ArrayList<>();
        missing.forEach((name, count) -> {
            if (names.size() < MAX_NAMES) names.add(counted ? count + " × " + name : name);
        });
        String shown = String.join(", ", names);
        int others = missing.size() - names.size();
        return others == 0 ? shown : Ui.t("version.more", shown, others);
    }

    private VersionWarning() {}
}
