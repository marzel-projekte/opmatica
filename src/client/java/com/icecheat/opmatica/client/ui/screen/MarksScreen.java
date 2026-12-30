package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.creative.Marks;
import com.icecheat.opmatica.client.creative.Marks.Kind;
import com.icecheat.opmatica.client.creative.Marks.Mark;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.List;
import java.util.Locale;

/** The notes and the named places of the schematic in which the player is. */
public final class MarksScreen extends WindowScreen {
    private static final float INSET = 16, ROW = 54, GAP = 14;
    /** The player usually comes back for the same. */
    private static Kind kind = Kind.NOTE;

    private final Screen parent;
    private final TextField text = new TextField(Marks.MAX_TEXT);

    public MarksScreen(Screen parent) {
        super(Text.translatable("opmatica.ui.marks.title"));
        this.parent = parent;
    }

    private static String text(String key, Object... values) { return Ui.t("marks." + key, values); }
    private static String ofKind(String key) { return text(kind.name().toLowerCase(Locale.ROOT) + "." + key); }

    @Override
    protected float content(Ui ui, Rect area) {
        float y = area.y();
        Kind chosen = Kind.values()[ui.segmented("marks/kind", new Rect(area.x(), y, area.w(), 34), new String[]{text("note.all"), text("place.all")}, kind.ordinal())];
        if (chosen != kind) {
            kind = chosen;
            text.set("");
        }
        y += 34 + GAP;
        if (Room.mayBuild()) {
            float button = ui.buttonWidth(ofKind("add")) + 12;
            boolean entered = ui.textField("marks/text", new Rect(area.x(), y, area.w() - button - 8, 34), text, null, ofKind("hint"));
            if (ui.button("marks/add", new Rect(area.right() - button, y, button, 34), ofKind("add"), Ui.ButtonStyle.ACCENT) || entered) {
                Marks.add(kind, text.text());
                text.set("");
            }
            y += 34 + GAP;
        }
        List<Mark> marks = Marks.all().stream().filter(mark -> mark.kind() == kind).toList();
        if (marks.isEmpty()) {
            ui.paragraph(ofKind("empty"), TextStyle.BODY, area.x(), y + 8, area.w(), Theme.TEXT_SECONDARY);
            return y + ui.paragraphHeight(ofKind("empty"), TextStyle.BODY, area.w()) + 4;
        }
        Rect card = new Rect(area.x(), y, area.w(), marks.size() * ROW);
        ui.card(card);
        for (int i = 0; i < marks.size(); i++) {
            Rect row = new Rect(card.x() + INSET, y + i * ROW, card.w() - 2 * INSET, ROW);
            if (i > 0) ui.line(row.x(), row.y(), row.w());
            if (ui.visible(row)) row(ui, row, "marks/" + i, marks.get(i));
        }
        return card.bottom();
    }

    private void row(Ui ui, Rect row, String id, Mark mark) {
        float right = row.right();
        if (Room.mayBuild()) {
            right -= 32;
            if (ui.quietButton(id + "/remove", new Rect(right, row.centerY() - 16, 32, 32), Icon.TRASH, text("remove"), Theme.TEXT_SECONDARY, true)) Marks.remove(mark);
            right -= 6;
        }
        float button = ui.buttonWidth(text("visit"));
        right -= button;
        if (ui.button(id + "/visit", new Rect(right, row.centerY() - 16, button, 32), text("visit"), Ui.ButtonStyle.NEUTRAL)) {
            later(() -> {
                Marks.visit(mark);
                client.setScreen(null);
            });
        }
        float width = right - 12 - row.x();
        ui.textFit(mark.text(), TextStyle.LABEL, row.x(), row.centerY() - 9, width, Theme.TEXT);
        ui.textFit(text("about", mark.author(), SchematicTile.number(Marks.distance(mark))), TextStyle.CAPTION, row.x(), row.centerY() + 10, width, Theme.TEXT_SECONDARY);
    }

    @Override protected void footer(Ui ui, Rect area) { doneButton(ui, area, Ui.ButtonStyle.ACCENT); }

    /** The visit has ended, for example because the player was hurt. */
    @Override
    public void tick() {
        if (!CreativeMode.isActive()) client.setScreen(null);
    }

    @Override public void close() { client.setScreen(CreativeMode.isActive() ? parent : null); }
}
