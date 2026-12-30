package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.creative.Contest;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

/** The time that is left in a building contest, at the top of the screen. */
final class ContestClock {
    private static final float PAD = 10, HEIGHT = 22, TOP = 6;

    static void render(DrawContext context) {
        int left = Contest.secondsLeft();
        MinecraftClient client = MinecraftClient.getInstance();
        if (left < 0 || client.options.hudHidden || client.debugHudEntryList.isF3Enabled()) return;
        HudLink.update(false);
        String time = left == 0 ? Ui.t("contest.over") : left >= 3600 ? String.format("%d:%02d:%02d", left / 3600, left / 60 % 60, left % 60) : String.format("%d:%02d", left / 60, left % 60);
        String text = Ui.t(left > 0 && !Contest.takesPart() ? "contest.clock_guest" : "contest.clock", time);
        float scale = HudSettings.scale(), width = client.textRenderer.getWidth(text) + 2 * PAD;
        HudCanvas.draw(context, HudLook.current(), HudSettings.opacity(), (client.getWindow().getScaledWidth() - width * scale) / 2, TOP, scale, canvas -> {
            canvas.panel(width, HEIGHT, HEIGHT / 2);
            canvas.text(text, PAD, HEIGHT / 2, HudCard.TEXT);
        });
    }

    private ContestClock() {}
}
