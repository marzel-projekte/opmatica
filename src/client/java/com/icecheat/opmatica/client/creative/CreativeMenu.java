package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.screen.CreativeDock;
import com.icecheat.opmatica.client.ui.screen.CreativeDock.Tone;
import com.icecheat.opmatica.client.ui.screen.HistoryScreen;
import com.icecheat.opmatica.client.ui.screen.MarksScreen;
import com.icecheat.opmatica.client.ui.screen.OPMaticaScreen;
import com.icecheat.opmatica.client.ui.screen.TogetherScreen;
import com.icecheat.opmatica.client.ui.screen.WorldRulesScreen;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Adds what a schematic needs to Minecraft's own menu while the player is inside of it. */
public final class CreativeMenu {
    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (CreativeMode.isActive() && screen instanceof GameMenuScreen menu && menu.shouldShowMenu()) addButtons(client, screen);
        });
    }

    private static void addButtons(MinecraftClient client, Screen screen) {
        CreativeMode mode = CreativeMode.active();
        Workspace workspace = mode.workspace();
        ButtonWidget[] changing = new ButtonWidget[4];
        CreativeDock dock = new CreativeDock(screen, () -> {
            boolean editable = Room.mayBuild() && workspace.isReady();
            changing[0].active = workspace.isChanged() && !workspace.isSaving();
            changing[1].active = editable && workspace.editor().canUndo();
            changing[2].active = editable && workspace.editor().canRedo();
            // Everything that happens by itself happens in the world of the host.
            changing[3].active = Room.current() == null || Room.current().isHost();
        });
        changing[0] = dock.add(Icon.SAVE, label("save"), Tone.MAIN, ignored -> {
            CreativeMode.flush();
            save(client, workspace);
        });
        changing[1] = dock.add(Icon.UNDO, label("undo"), Tone.NORMAL, ignored -> mode.undo(false));
        changing[2] = dock.add(Icon.REDO, label("redo"), Tone.NORMAL, ignored -> mode.undo(true));
        dock.add(Icon.HISTORY, label("history"), Tone.NORMAL, ignored -> client.setScreen(new HistoryScreen(screen)));
        dock.add(Icon.FLAG, label("marks"), Tone.NORMAL, ignored -> client.setScreen(new MarksScreen(screen)));
        dock.nextGroup();
        dock.add(Icon.PERSON, label(modeName(mode)), Tone.NORMAL, pressed -> {
            mode.setSpectator(!mode.isSpectator());
            pressed.setMessage(label(modeName(mode)));
        });
        changing[3] = dock.add(Icon.MAP, label("world"), Tone.NORMAL, ignored -> client.setScreen(new WorldRulesScreen(screen)));
        dock.add(Icon.USER, label("together"), Tone.NORMAL, ignored -> client.setScreen(new TogetherScreen(screen)));
        dock.nextGroup();
        dock.add(Icon.LIBRARY, label("menu"), Tone.NORMAL, ignored -> OPMaticaScreen.open());
        dock.add(Icon.LEAVE, label("back"), Tone.LEAVE, ignored -> {
            CreativeMode.leave();
            client.setScreen(OPMaticaScreen.onPlayerPage());
        });
        dock.show();
    }

    private static String modeName(CreativeMode mode) { return mode.isSpectator() ? "spectator" : Room.mayBuild() ? "creative" : "guest"; }

    private static Text label(String name) { return Text.translatable("opmatica.ui.creative.menu." + name); }

    private static void save(MinecraftClient client, Workspace workspace) {
        if (!workspace.isReady() || workspace.isSaving()) return;
        // The other formats are only read, so the result is a new file.
        String title = workspace.info().format() == SchematicFormat.LITEMATIC ? null : freeName(workspace.info());
        String description = workspace.editor().document().description();
        workspace.save(title, (saved, problem) -> finished(client, saved, description));
    }

    private static String freeName(SchematicInfo info) {
        SchematicLibrary library = SchematicLoader.library();
        String title = info.title(), name = title;
        for (int i = 2; library.checkNewName(name, info.folder()) == SchematicLibrary.Problem.EXISTS; i++) name = title + " " + i;
        return name;
    }

    private static void finished(MinecraftClient client, SchematicInfo saved, String description) {
        Text text = saved == null ? Text.translatable("opmatica.ui.editor.save_failed") : Text.translatable("opmatica.ui.editor.saved", saved.title());
        if (saved != null) {
            // Placements belong to the world of the server.
            CreativeMode.inServerWorld(() -> {
                if (client.world != null) SchematicLoader.showSaved(saved, description);
            });
            SchematicLoader.library().markUsed(saved);
            ConfigManager.save();
        }
        client.inGameHud.setOverlayMessage(text, false);
        client.getNarratorManager().narrateSystemImmediately(text);
    }

    private CreativeMenu() {}
}
