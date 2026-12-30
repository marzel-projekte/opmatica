package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.history.Checkpoint;
import com.icecheat.opmatica.client.history.Checkpoint.Kind;
import com.icecheat.opmatica.client.history.History;
import com.icecheat.opmatica.client.history.History.Work;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Shows the kept states of the schematic in which the player is, and goes back to one of them. */
public final class HistoryScreen extends WindowScreen {
    private static final float INSET = 16, ROW = 68, PICTURE = 52, GAP = 12, CHOICE = 270;
    private static final int[] MINUTES = {0, 2, 5, 15};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Screen parent;
    /** The one that is being loaded, or null. */
    private Checkpoint wanted;
    /** The one that needs a second click, because others build in the schematic as well. */
    private Checkpoint asked;
    private boolean failed;

    public HistoryScreen(Screen parent) {
        super(Text.translatable("opmatica.ui.history.title"));
        this.parent = parent;
        if (History.current() != null) History.current().refresh();
    }

    private static String text(String key, Object... values) { return Ui.t("history." + key, values); }

    private static boolean isAlone() { return Room.current() == null || Room.current().players().size() < 2; }

    @Override
    protected float content(Ui ui, Rect area) {
        History history = History.current();
        if (history == null) return area.y();
        float y = paragraph(ui, area, area.y(), text(Room.mayBuild() ? "text" : "text.guest"), Theme.TEXT_SECONDARY);
        if (Room.mayBuild() && !isAlone()) y = paragraph(ui, area, y + 4, text("text.room"), Theme.WARNING);
        if (failed || history.hasFailed()) y = paragraph(ui, area, y + 4, text(failed ? "back_failed" : "failed"), Theme.WARNING);
        y = every(ui, area, y + GAP) + GAP;
        List<Checkpoint> checkpoints = history.checkpoints();
        if (checkpoints.isEmpty()) return paragraph(ui, area, y, text(history.isListed() ? "empty" : "loading"), Theme.TEXT_SECONDARY);
        Rect card = new Rect(area.x(), y, area.w(), checkpoints.size() * ROW);
        ui.card(card);
        for (int i = 0; i < checkpoints.size(); i++) {
            Rect row = new Rect(card.x() + INSET, y + i * ROW, card.w() - 2 * INSET, ROW);
            if (i > 0) ui.line(row.x(), row.y(), row.w());
            if (ui.visible(row)) row(ui, row, history, checkpoints.get(i), i + 1 < checkpoints.size() ? checkpoints.get(i + 1) : null);
        }
        return card.bottom();
    }

    private static float paragraph(Ui ui, Rect area, float y, String text, int color) {
        ui.paragraph(text, TextStyle.BODY, area.x(), y + 8, area.w(), color);
        return y + ui.paragraphHeight(text, TextStyle.BODY, area.w()) + 4;
    }

    /** How often a state is kept. */
    private static float every(Ui ui, Rect area, float y) {
        float width = area.w() - 2 * INSET, choice = Math.min(CHOICE, width / 2), label = width - choice - 12;
        Rect card = new Rect(area.x(), y, area.w(), 42 + ui.paragraphHeight(text("every.text"), TextStyle.CAPTION, label));
        ui.card(card);
        ui.textFit(text("every"), TextStyle.LABEL, card.x() + INSET, y + 20, label, Theme.TEXT);
        ui.paragraph(text("every.text"), TextStyle.CAPTION, card.x() + INSET, y + 39, label, Theme.TEXT_SECONDARY);
        String[] labels = new String[MINUTES.length];
        int before = MINUTES.length - 1;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = MINUTES[i] == 0 ? text("every.off") : text("every.minutes", MINUTES[i]);
            // Somebody may have written another number into the file.
            if (History.minutes() <= MINUTES[i]) before = Math.min(before, i);
        }
        int chosen = ui.segmented("history/every", new Rect(card.right() - INSET - choice, card.centerY() - 16, choice, 32), labels, before);
        if (chosen != before) History.setMinutes(MINUTES[chosen]);
        return card.bottom();
    }

    private void row(Ui ui, Rect row, History history, Checkpoint checkpoint, Checkpoint older) {
        String id = "history/" + checkpoint.time();
        Rect picture = new Rect(row.x(), row.centerY() - PICTURE / 2, PICTURE, PICTURE);
        ui.gradient(picture, 6, Theme.COVER_TOP, Theme.COVER_BOTTOM);
        Optional<PixelImage> preview = SchematicLoader.library().preview(checkpoint.info());
        if (preview != null) {
            if (preview.isPresent()) ui.image(preview.get(), picture);
            else ui.icon(Icon.BOX, picture.centerX(), picture.centerY(), 20, Theme.TEXT_SECONDARY);
        }

        float right = row.right() - 32;
        if (ui.quietButton(id + "/delete", new Rect(right, row.centerY() - 16, 32, 32), Icon.TRASH, text("delete"), Theme.TEXT_SECONDARY, wanted == null)) {
            history.delete(checkpoint);
        }
        if (Room.mayBuild()) {
            boolean asks = checkpoint.equals(asked);
            String label = text(checkpoint.equals(wanted) ? "going" : asks ? "back_all" : "back");
            float width = Math.max(ui.buttonWidth(text("back")), ui.buttonWidth(label));
            right -= width + 6;
            if (ui.button(id + "/back", new Rect(right, row.centerY() - 16, width, 32), label, asks ? Ui.ButtonStyle.DANGER : Ui.ButtonStyle.NEUTRAL)
                    && history.work() == Work.NONE) {
                if (asks || isAlone()) goBack(history, checkpoint);
                else asked = checkpoint;
            }
        }
        float x = picture.right() + 12, width = right - 12 - x;
        if (checkpoint.kind() == Kind.MARKED) {
            ui.icon(Icon.PIN, x + 7, row.centerY() - 9, 14, ui.accent().light());
            ui.textFit(when(checkpoint.time()), TextStyle.LABEL, x + 19, row.centerY() - 9, width - 19, Theme.TEXT);
        } else {
            ui.textFit(when(checkpoint.time()), TextStyle.LABEL, x, row.centerY() - 9, width, Theme.TEXT);
        }
        ui.textFit(about(checkpoint, older), TextStyle.CAPTION, x, row.centerY() + 10, width, Theme.TEXT_SECONDARY);
    }

    private static String about(Checkpoint checkpoint, Checkpoint older) {
        String blocks = text("blocks", SchematicTile.number(checkpoint.blocks()));
        long more = older == null ? 0 : checkpoint.blocks() - older.blocks();
        if (more != 0) blocks += " (" + (more > 0 ? "+" : "−") + SchematicTile.number(Math.abs(more)) + ")";
        return text("kind." + checkpoint.kind().name().toLowerCase(Locale.ROOT)) + " · " + blocks;
    }

    private static String when(long time) {
        ZonedDateTime then = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault());
        LocalDate day = then.toLocalDate(), today = LocalDate.now();
        String clock = TIME.format(then);
        if (day.equals(today)) return text("today", clock);
        if (day.equals(today.minusDays(1))) return text("yesterday", clock);
        return text("day", DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day), clock);
    }

    private void goBack(History history, Checkpoint checkpoint) {
        asked = null;
        failed = false;
        wanted = checkpoint;
        history.goBack(checkpoint, worked -> {
            wanted = null;
            failed = !worked;
            if (!worked) return;
            if (client.currentScreen == this) client.setScreen(null);
            client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.history.done", when(checkpoint.time())), false);
        });
    }

    @Override
    protected void footer(Ui ui, Rect area) {
        History history = History.current();
        if (history != null) {
            boolean works = history.work() == Work.KEEPING;
            String label = text(works ? "marking" : "mark");
            float width = Math.max(ui.buttonWidth(text("mark")), ui.buttonWidth(text("marking")));
            if (ui.button("history/mark", new Rect(area.x(), area.y(), width, area.h()), label, Ui.ButtonStyle.NEUTRAL)) history.mark();
            String film = Ui.t("timelapse.title");
            if (history.checkpoints().size() > 1 && CreativeMode.isActive()
                    && ui.button("history/film", new Rect(area.x() + width + 8, area.y(), ui.buttonWidth(film), area.h()), film, Ui.ButtonStyle.NEUTRAL)) {
                Workspace workspace = history.workspace();
                later(() -> client.setScreen(new TimeLapseScreen(this, workspace.info(), workspace)));
            }
        }
        doneButton(ui, area, Ui.ButtonStyle.ACCENT);
    }

    /** The visit has ended, for example because the player was hurt. */
    @Override
    public void tick() {
        if (!CreativeMode.isActive()) client.setScreen(null);
    }

    @Override public void close() { client.setScreen(parent); }
}
