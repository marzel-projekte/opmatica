package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.config.ConfigData.HudPlace;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.Placements.Progress;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.MaterialsView;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;

/** How much of the schematic is built. */
final class ProgressCard extends HudCard {
    private static final float TITLE = PAD + COVER + 10;

    @Override boolean visible(Build build) { return HudSettings.bar(); }

    @Override float height(Build build, float room) { return HEADER + (build.progress() == null ? 0 : BAR + LINE + (hasPace(build.progress()) ? LINE : 0)) + END; }
    private static boolean hasPace(Progress progress) { return progress.pace() != null && progress.pace().left() >= 0 && !progress.done(); }
    @Override float leastHeight(Build build) { return height(build, 0); }

    @Override
    void render(HudCanvas canvas, Build build, float height) {
        Progress progress = build.progress();
        boolean done = progress != null && progress.done();
        canvas.cover(PAD, PAD, COVER, done ? Icon.CHECK : Icon.HAMMER, done ? Theme.GOOD : canvas.look().accent());
        float right = WIDTH - PAD;
        canvas.textFit(build.name(), TITLE, PAD + 12.5F, right - TITLE, TEXT);
        String state = progress == null ? Ui.t("hud.counting") : done ? Ui.t("hud.done") : Ui.t("hud.left", SchematicTile.number(progress.total() - progress.built()));
        canvas.textFit(state, TITLE, PAD + 25.5F, right - TITLE, SUBTLE);
        if (progress == null) return;

        canvas.bar(PAD, HEADER, right - PAD, 4, progress.part());
        canvas.text(SchematicTile.number(progress.built()), PAD, HEADER + 10.5F, FAINT);
        canvas.textRight(SchematicTile.number(progress.total()), right, HEADER + 10.5F, FAINT);
        float line = HEADER + BAR + 5.5F;
        canvas.largeText(progress.percent() + " %", PAD, line, TEXT);
        if (progress.wrong() > 0) canvas.signalRight(Ui.t("hud.wrong", SchematicTile.number(progress.wrong())), right, line, Theme.WARNING);
        if (!hasPace(progress)) return;
        canvas.text(Ui.t("hud.pace", SchematicTile.number(progress.pace().perHour())), PAD, line + LINE, SUBTLE);
        canvas.textRight(Ui.t("hud.time_left", MaterialsView.duration(progress.pace().left())), right, line + LINE, SUBTLE);
    }

    @Override HudSettings.Spot spot() { return HudSettings.barSpot(); }
    @Override HudPlace place() { return HudSettings.barPlace(); }
    @Override void moveTo(HudPlace place) { HudSettings.setBarPlace(place); }
}
