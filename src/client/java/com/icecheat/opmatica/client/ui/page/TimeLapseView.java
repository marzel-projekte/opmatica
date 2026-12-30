package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.history.Checkpoint;
import com.icecheat.opmatica.client.history.TimeLapse;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.ui.LookTable;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.function.Function;

/** The film of a schematic in 3D with its controls. */
public final class TimeLapseView {
    private static final int[] SPEEDS = {1, 2, 4, 8};
    private static final String[] SPEED_LABELS = {"1×", "2×", "4×", "8×"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault());

    private final TimeLapse film;
    private final Function<BlockState, Look> looks;
    private final LookTable table = new LookTable();
    private final ScenePane pane = new ScenePane("timelapse");
    private BlockGrid drawn;
    private BlockPos offset;
    private int speed;

    public TimeLapseView(SchematicInfo info, Function<BlockState, Look> looks) {
        film = new TimeLapse(info);
        this.looks = looks;
    }

    public void close() {
        film.close();
        drawn = null;
    }

    public void togglePlaying() { film.setPlaying(!film.isPlaying()); }

    public void render(Ui ui, Rect area) {
        film.proceed(ui.deltaSeconds(), SPEEDS[speed]);
        Rect picture = new Rect(area.x(), area.y(), area.w(), area.h() - 58);
        BlockGrid grid = film.grid();
        if (film.isListed() && film.size() < 2 || grid == null) {
            boolean few = film.isListed() && film.size() < 2;
            ui.icon(few ? Icon.FILM : Icon.BOX, picture.centerX(), picture.centerY() - 40, 44, 0xFF55555B);
            ui.textCentered(Ui.t(few ? "timelapse.empty" : "timelapse.loading"), TextStyle.HEADLINE, picture.centerX(), picture.centerY() + 6, picture.w(), Theme.TEXT);
            if (few) {
                float width = Math.min(440, picture.w());
                ui.paragraph(Ui.t("timelapse.empty_text"), TextStyle.BODY, picture.centerX() - width / 2, picture.centerY() + 34, width, Theme.TEXT_SECONDARY);
            }
            return;
        }
        if (grid != drawn) {
            // The schematic has grown, but its blocks stay where they are in the picture.
            if (drawn != null) pane.follow(grid, offset.getX() - film.offset().getX(), offset.getY() - film.offset().getY(), offset.getZ() - film.offset().getZ());
            drawn = grid;
            offset = film.offset();
        }
        pane.render(ui, picture, grid, table.of(grid, looks), 0, grid.height - 1, null);
        controls(ui, new Rect(area.x(), area.bottom() - 46, area.w(), 46));
    }

    private void controls(Ui ui, Rect bar) {
        float center = bar.y() + 16;
        if (ui.iconButton("timelapse/play", new Rect(bar.x(), center - 16, 32, 32), film.isPlaying() ? Icon.PAUSE : Icon.PLAY, true)) togglePlaying();
        float choice = 150;
        speed = ui.segmented("timelapse/speed", new Rect(bar.right() - choice, center - 15, choice, 30), SPEED_LABELS, speed);
        int last = film.size() - 1, before = film.index();
        int chosen = ui.slider("timelapse/state", new Rect(bar.x() + 46, center - 12, bar.w() - choice - 64, 24), before, 0, last);
        if (chosen != before) film.show(chosen);
        Checkpoint state = film.state();
        ui.textFit(Ui.t("timelapse.state", film.index() + 1, last + 1, SchematicTile.plainSpaces(TIME.format(Instant.ofEpochMilli(state.time()))), SchematicTile.number(state.blocks())),
                TextStyle.CAPTION, bar.x() + 48, bar.bottom() - 6, bar.w() - choice - 64, Theme.TEXT_SECONDARY);
    }
}
