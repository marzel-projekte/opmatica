package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.Ui;

/** Saves the opened schematic and tells the player how it went. */
record SchematicSaver(HubHost host, Overlay overlay) {
    void save() {
        Workspace workspace = host.workspace();
        if (workspace.isSaving()) return;
        if (workspace.info().format() != SchematicFormat.LITEMATIC) {
            // The other formats are only read, so the result is a new file.
            saveCopy();
            return;
        }
        workspace.save(null, this::finished);
    }

    /** Asks for a name first. */
    void saveCopy() {
        Workspace workspace = host.workspace();
        if (workspace.isSaving()) return;
        TextField name = new TextField(100);
        name.set(workspace.info().title() + (workspace.info().format() == SchematicFormat.LITEMATIC ? " 2" : ""));
        overlay.show(new Overlay.Dialog(Ui.t("editor.copy_title"), Ui.t("editor.copy_text"), Ui.t("editor.save"), false, name, entered -> {
            SchematicLibrary.Problem problem = host.library().checkNewName(entered, workspace.info().folder());
            if (problem != null) return LibraryPage.describe(problem);
            workspace.save(entered.strip(), this::finished);
            return null;
        }));
    }

    private void finished(SchematicInfo saved, SchematicLibrary.Problem problem) {
        if (saved == null) {
            overlay.notice(problem == SchematicLibrary.Problem.FAILED ? Ui.t("editor.save_failed") : LibraryPage.describe(problem), false);
            return;
        }
        host.reloadPlacements(saved);
        host.library().markUsed(saved);
        host.saveConfig();
        overlay.notice(Ui.t("editor.saved", saved.title()), true);
    }
}
