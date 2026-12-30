package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.creative.Pasting;
import com.icecheat.opmatica.client.creative.Pasting.Control;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.progress.HudSettings.Spot;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;

import java.util.Locale;

/** What is about to be pasted into the schematic in which the player is, and the keys for it. */
final class PasteCard {
    private static final float WIDTH = HudCard.WIDTH, PAD = HudCard.PAD, LINE = 13;
    private static final float HEIGHT = HudCard.HEADER + Control.values().length * LINE + HudCard.END;

    private static HudBox box;

    /** Where the card is, or null. */
    static HudBox box() { return box; }

    static void render(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        Pasting pasting = CreativeMode.pasting();
        box = null;
        if (pasting == null || client.options.hudHidden || client.debugHudEntryList.isF3Enabled()) return;
        HudLink.update(false);
        float scale = HudSettings.scale();
        box = HudBox.free(Spot.RIGHT, client.getWindow().getScaledWidth(), client.getWindow().getScaledHeight(), WIDTH * scale, HEIGHT * scale,
                room -> HEIGHT * scale, HudLink.panels());
        HudCanvas.draw(context, HudLook.current(), HudSettings.opacity(), box.x(), box.y(), scale, canvas -> draw(canvas, pasting, client));
    }

    private static void draw(HudCanvas canvas, Pasting pasting, MinecraftClient client) {
        canvas.panel(WIDTH, HEIGHT, HudCard.RADIUS);
        canvas.cover(PAD, PAD, HudCard.COVER, Icon.BOX, canvas.look().accent());
        float title = PAD + HudCard.COVER + 10, right = WIDTH - PAD;
        canvas.textFit(pasting.name(), title, PAD + 12.5F, right - title, HudCard.TEXT);
        String size = pasting.size();
        canvas.textFit(size == null ? Ui.t("paste.preparing") : size, title, PAD + 25.5F, right - title, HudCard.SUBTLE);
        float y = HudCard.HEADER + LINE / 2;
        for (Control control : Control.values()) {
            KeyBinding key = control.key(client.options);
            String button = key == null ? Ui.t("paste.wheel") : key.getBoundKeyLocalizedText().getString();
            canvas.textFit(button, PAD, y, WIDTH / 2 - PAD - 6, HudCard.SUBTLE);
            canvas.textFit(Ui.t("paste.control." + action(control, pasting.isHeld())), WIDTH / 2, y, right - WIDTH / 2, HudCard.TEXT);
            y += LINE;
        }
    }

    private static String action(Control control, boolean held) {
        if (held && control == Control.HOLD) return "release";
        if (held && control == Control.MOVE) return "move_held";
        return control.name().toLowerCase(Locale.ROOT);
    }

    private PasteCard() {}
}
