package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.ui.Placements;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.Locale;

/** Position, rotation and mirroring of a placement or of one of its regions. */
final class SpotEditor {
    interface Target {
        void move(BlockPos origin);
        void turn(BlockRotation rotation, BlockMirror mirror);
        void lock(Direction.Axis axis, boolean locked);
    }

    private static final int[] STEPS = {1, 8, 16, 64};
    private static final float INSET = 16, ROW = 40;

    private final TextField[] fields = {new TextField(9), new TextField(9), new TextField(9)};
    private final boolean[] typing = new boolean[3];
    private BlockPos shown;
    private int step;

    /** Forgets what was typed, because something else is shown from now on. */
    void reset() { shown = null; }

    /** @param player where the player stands, or null. Returns the bottom of the controls. */
    float render(Ui ui, String id, float x, float y, float width, Placements.Spot spot, BlockPos player, Target target) {
        boolean free = !spot.locked();
        Rect card = new Rect(x, y, width, 58 + 3 * ROW + 46);
        ui.card(card);
        float left = x + INSET, right = card.right() - INSET;
        ui.text(Ui.t("placed.position"), TextStyle.HEADLINE, left, y + 27, Theme.TEXT);
        String[] steps = new String[STEPS.length];
        for (int i = 0; i < steps.length; i++) steps[i] = Integer.toString(STEPS[i]);
        float stepWidth = Math.min(176, width * 0.55F);
        step = ui.segmented(id + "/step", new Rect(right - stepWidth, y + 13, stepWidth, 28), steps, step);

        BlockPos origin = spot.origin();
        int[] values = {origin.getX(), origin.getY(), origin.getZ()}, wanted = values.clone();
        if (!origin.equals(shown)) {
            shown = origin;
            for (int i = 0; i < 3; i++) fields[i].set(Integer.toString(values[i]));
        }
        for (int i = 0; i < 3; i++) {
            Direction.Axis axis = Direction.Axis.VALUES[i];
            float top = y + 54 + i * ROW, center = top + 16;
            boolean held = spot.lockedAxes().contains(axis), open = free && !held;
            ui.text(axis.asString().toUpperCase(Locale.ROOT), TextStyle.LABEL, left, center, Theme.TEXT_SECONDARY);
            if (ui.iconButton(id + "/minus" + i, new Rect(left + 22, top, 32, 32), Icon.MINUS, open)) wanted[i] -= STEPS[step];
            if (ui.iconButton(id + "/plus" + i, new Rect(right - 72, top, 32, 32), Icon.PLUS, open)) wanted[i] += STEPS[step];
            if (ui.quietButton(id + "/lock" + i, new Rect(right - 32, top, 32, 32), held ? Icon.LOCK : Icon.UNLOCK,
                    Ui.t(held ? "placed.axis_unlock" : "placed.axis_lock"), held ? ui.accent().light() : 0xFF6E6E75, free)) target.lock(axis, !held);
            Rect field = new Rect(left + 62, top, right - 80 - left - 62, 32);
            if (!open) {
                ui.rounded(field, 9, Theme.CARD);
                ui.textCentered(Integer.toString(values[i]), TextStyle.BODY, field.centerX(), center, field.w(), Theme.TEXT_SECONDARY);
                continue;
            }
            boolean entered = ui.textField(id + "/field" + i, field, fields[i], null, "");
            boolean active = ui.typingField() == fields[i];
            // Leaving the field counts like the enter key.
            if (entered || typing[i] && !active) {
                try {
                    wanted[i] = Integer.parseInt(fields[i].text().strip());
                } catch (NumberFormatException e) {
                    fields[i].set(Integer.toString(values[i]));
                }
            }
            typing[i] = active;
        }
        BlockPos next = new BlockPos(wanted[0], wanted[1], wanted[2]);
        if (!next.equals(origin)) target.move(next);
        if (ui.actionButton(id + "/here", new Rect(left, card.bottom() - 48, right - left, 34), Icon.TARGET, Ui.t("editor.place_here"),
                free && player != null)) target.move(player);

        Rect turning = new Rect(x, card.bottom() + 12, width, 100);
        ui.card(turning);
        float control = Math.min(190, width * 0.6F);
        ui.text(Ui.t("placed.rotation"), TextStyle.BODY, left, turning.y() + 29, Theme.TEXT);
        ui.text(Ui.t("placed.mirror"), TextStyle.BODY, left, turning.y() + 71, Theme.TEXT);
        String mirror = Ui.t("editor.place_mirror." + spot.mirror().asString());
        int turned = 0, mirrored = 0;
        Rect first = new Rect(right - control, turning.y() + 13, control, 32), second = new Rect(right - control, turning.y() + 55, control, 32);
        if (free) {
            turned = ui.selector(id + "/rotation", first, spot.rotation().ordinal() * 90 + "°");
            mirrored = ui.selector(id + "/mirror", second, mirror);
        } else {
            ui.textRight(spot.rotation().ordinal() * 90 + "°", TextStyle.LABEL, right, first.centerY(), Theme.TEXT_SECONDARY);
            ui.textRight(mirror, TextStyle.LABEL, right, second.centerY(), Theme.TEXT_SECONDARY);
        }
        if (turned != 0) target.turn(spot.rotation().rotate(turned > 0 ? BlockRotation.CLOCKWISE_90 : BlockRotation.COUNTERCLOCKWISE_90), spot.mirror());
        if (mirrored != 0) {
            BlockMirror[] mirrors = BlockMirror.values();
            target.turn(spot.rotation(), mirrors[Math.floorMod(spot.mirror().ordinal() + mirrored, mirrors.length)]);
        }
        return turning.bottom();
    }
}
