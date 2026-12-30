package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.creative.Contest;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.together.Role;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.OnlineSection;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Opens the schematic for others and shows who is there. */
public final class TogetherScreen extends WindowScreen {
    private static final float INSET = 16, ROW = 54, GAP = 12, ROLES = 190;
    private static final Role[] GIVEN = {Role.BUILDER, Role.GUEST};
    private static final long COPIED_NANOS = 2_000_000_000L;

    private final Screen parent;
    private long copiedAt;
    /** The player wants to make the room public and reads the warning. */
    private boolean asked;
    // The contest that the owner prepares.
    private static int minutes = 30, size = 1;
    private boolean tooBig;

    public TogetherScreen(Screen parent) {
        super(Text.translatable("opmatica.ui.together.title"));
        this.parent = parent;
        copiedAt = System.nanoTime() - COPIED_NANOS;
    }

    private static String text(String key, Object... values) { return Ui.t("together." + key, values); }
    private static String text(Role role) { return text("role." + role.name().toLowerCase(Locale.ROOT)); }

    @Override
    protected float content(Ui ui, Rect area) {
        Room room = Room.current();
        if (room == null) return start(ui, area);
        if (room.state() == Room.State.CONNECTING) return paragraph(ui, area, area.y(), text("connecting"));
        if (room.state() == Room.State.RECONNECTING) return paragraph(ui, area, area.y(), text("reconnecting"));
        float y = players(ui, area, code(ui, area, room) + GAP, room);
        if (room.isOwner() && room.open() != null) y = open(ui, area, y + GAP, room);
        if (room.isOwner()) y = contest(ui, area, y + GAP, room);
        if (room.isOwner()) y = settings(ui, area, y + GAP, room);
        return room.isHost() ? y : paragraph(ui, area, y + GAP, text("host_text"));
    }

    private static float paragraph(Ui ui, Rect area, float y, String text) {
        ui.paragraph(text, TextStyle.BODY, area.x(), y + 8, area.w(), Theme.TEXT_SECONDARY);
        return y + ui.paragraphHeight(text, TextStyle.BODY, area.w()) + 4;
    }

    private static float warning(Ui ui, Rect area, float y, String text) {
        float width = area.w() - 2 * INSET - 28;
        Rect card = new Rect(area.x(), y, area.w(), 24 + ui.paragraphHeight(text, TextStyle.BODY, width));
        ui.card(card);
        ui.icon(Icon.ALERT, card.x() + INSET + 8, card.centerY(), 18, Theme.WARNING);
        ui.paragraph(text, TextStyle.BODY, card.x() + INSET + 28, y + 20, width, Theme.WARNING);
        return card.bottom();
    }

    private static float start(Ui ui, Rect area) {
        boolean allowed = Online.isAllowed(Online.Service.TOGETHER);
        float y = paragraph(ui, area, area.y(), text(allowed ? "open_text" : "allow_text")) + GAP;
        if (allowed) y = warning(ui, area, y, text("copy_warning")) + GAP;
        String label = text(allowed ? "open" : "allow");
        Rect button = new Rect(area.x(), y, ui.buttonWidth(label) + 24, 36);
        if (ui.button("room/start", button, label, Ui.ButtonStyle.ACCENT)) {
            if (allowed) CreativeMode.openRoom();
            else OnlineSection.allow(Online.Service.TOGETHER);
        }
        return button.bottom();
    }

    private float code(Ui ui, Rect area, Room room) {
        if (!room.hasCode()) return paragraph(ui, area, area.y(), text("public.guest_text"));
        float width = area.w() - 2 * INSET;
        Rect card = new Rect(area.x(), area.y(), area.w(), 70 + ui.paragraphHeight(text("code_text"), TextStyle.CAPTION, width));
        ui.card(card);
        float x = card.x() + INSET;
        ui.text(room.code(), TextStyle.LARGE_TITLE, x, card.y() + 30, ui.accent().light());
        String label = text(System.nanoTime() - copiedAt < COPIED_NANOS ? "copied" : "copy");
        float button = Math.max(ui.buttonWidth(text("copy")), ui.buttonWidth(text("copied")));
        if (ui.button("room/copy", new Rect(card.right() - INSET - button, card.y() + 14, button, 32), label, Ui.ButtonStyle.NEUTRAL)) {
            client.keyboard.setClipboard(room.code());
            copiedAt = System.nanoTime();
        }
        ui.paragraph(text("code_text"), TextStyle.CAPTION, x, card.y() + 64, width, Theme.TEXT_SECONDARY);
        return card.bottom();
    }

    private float players(Ui ui, Rect area, float y, Room room) {
        List<Room.Player> players = room.players();
        Rect card = new Rect(area.x(), y, area.w(), players.size() * ROW);
        ui.card(card);
        for (int i = 0; i < players.size(); i++) player(ui, new Rect(card.x() + INSET, y + i * ROW, card.w() - 2 * INSET, ROW), room, players.get(i), i > 0);
        return card.bottom();
    }

    private void player(Ui ui, Rect row, Room room, Room.Player player, boolean line) {
        if (line) ui.line(row.x(), row.y(), row.w());
        String id = "player/" + player.id();
        Rect face = new Rect(row.x(), row.centerY() - 15, 30, 30);
        PixelImage head = OPMaticaScreen.playerHeads().get(player.uuid().toString());
        if (head != null) ui.face(head, face, 7);
        else {
            ui.rounded(face, 7, Theme.CONTROL);
            ui.icon(Icon.USER, face.centerX(), face.centerY(), 17, Theme.TEXT_SECONDARY);
        }
        boolean decides = room.isOwner() && !player.you();
        float right = row.right();
        if (decides) {
            right -= 32;
            if (ui.quietButton(id + "/kick", new Rect(right, row.centerY() - 16, 32, 32), Icon.CLOSE, text("kick"), Theme.TEXT_SECONDARY, true)) room.remove(player.uuid());
            right -= 4;
        }
        if (!player.you()) {
            right -= 32;
            if (ui.quietButton(id + "/visit", new Rect(right, row.centerY() - 16, 32, 32), Icon.TARGET, text("visit"), Theme.TEXT, player.place() != null)) {
                Vec3d place = player.place();
                later(() -> {
                    client.setScreen(null);
                    CreativeMode.visit(place);
                });
            }
            right -= 10;
        }
        if (decides) {
            right -= ROLES;
            Role chosen = roles(ui, id + "/role", new Rect(right, row.centerY() - 16, ROLES, 32), player.role());
            if (chosen != player.role()) room.setRole(player.uuid(), chosen);
            right -= 12;
        }
        float x = face.right() + 12, width = right - x;
        ui.textFit(player.name(), TextStyle.LABEL, x, row.centerY() - 8, width, Theme.TEXT);
        String about = switch (player.version()) {
            case SAME -> text(player.role());
            case OLDER -> text(player.role()) + " · " + text("older_short");
            case NEWER -> text(player.role()) + " · " + text("newer_short");
        };
        ui.textFit(player.you() ? text("you", about) : about, TextStyle.CAPTION, x, row.centerY() + 10, width, Theme.TEXT_SECONDARY);
    }

    /** The two roles that the owner can give. */
    private static Role roles(Ui ui, String id, Rect area, Role now) {
        return GIVEN[ui.segmented(id, area, new String[]{text(GIVEN[0]), text(GIVEN[1])}, now.mayBuild() ? 0 : 1)];
    }

    /** The switch for the list in which everybody can see the room. */
    private float open(Ui ui, Rect area, float y, Room room) {
        float width = area.w() - 2 * INSET, x = area.x() + INSET;
        String explained = text("public.switch_text");
        Rect card = new Rect(area.x(), y, area.w(), ROW + 8 + ui.paragraphHeight(explained, TextStyle.CAPTION, width));
        ui.card(card);
        ui.textFit(text("public.switch"), TextStyle.LABEL, x, y + ROW / 2, width - Ui.TOGGLE_WIDTH - 12, Theme.TEXT);
        if (ui.toggle("room/public", card.right() - INSET - Ui.TOGGLE_WIDTH, y + (ROW - Ui.TOGGLE_HEIGHT) / 2, room.open())) {
            if (room.open()) room.setOpen(false);
            else asked = !asked;
        }
        ui.paragraph(explained, TextStyle.CAPTION, x, y + ROW + 4, width, Theme.TEXT_SECONDARY);
        if (!asked) return card.bottom();
        y = warning(ui, area, card.bottom() + GAP, text("public.copy_warning")) + GAP;
        String yes = text("public.confirm"), no = Ui.t("dialog.cancel");
        Rect button = new Rect(area.x(), y, ui.buttonWidth(yes), 34);
        if (ui.button("room/public/yes", button, yes, Ui.ButtonStyle.ACCENT)) {
            room.setOpen(true);
            asked = false;
        }
        if (ui.button("room/public/no", new Rect(button.right() + 10, y, ui.buttonWidth(no), 34), no, Ui.ButtonStyle.NEUTRAL)) asked = false;
        return button.bottom();
    }

    /** Starts a building contest with a time and a field for everybody, or ends it. */
    private float contest(Ui ui, Rect area, float y, Room room) {
        float width = area.w() - 2 * INSET, x = area.x() + INSET, right = area.right() - INSET;
        boolean running = Contest.isRunning();
        String explained = Ui.t("contest." + (running ? "running_text" : "text"));
        String unaware = running ? "" : room.withoutContests(), problem = unaware.isEmpty() ? tooBig ? Ui.t("contest.too_big") : null : Ui.t("contest.older", unaware);
        float texts = ui.paragraphHeight(explained, TextStyle.CAPTION, width) + (problem == null ? 0 : ui.paragraphHeight(problem, TextStyle.CAPTION, width) + 6);
        Rect card = new Rect(area.x(), y, area.w(), ROW + texts + 8 + (running ? 0 : 2 * 42));
        ui.card(card);
        String label = Ui.t("contest." + (running ? "end" : "start"));
        float button = ui.buttonWidth(label);
        ui.textFit(Ui.t("contest.title"), TextStyle.LABEL, x, y + ROW / 2, width - button - 12, Theme.TEXT);
        if (unaware.isEmpty() && ui.button("contest/go", new Rect(right - button, y + ROW / 2 - 16, button, 32), label, running ? Ui.ButtonStyle.NEUTRAL : Ui.ButtonStyle.ACCENT)) {
            if (running) Contest.end();
            else if (Contest.start(minutes, Contest.SIZES[size])) later(() -> client.setScreen(null));
            else tooBig = true;
        }
        y += ROW;
        ui.paragraph(explained, TextStyle.CAPTION, x, y + 4, width, Theme.TEXT_SECONDARY);
        if (problem != null) ui.paragraph(problem, TextStyle.CAPTION, x, y + 10 + ui.paragraphHeight(explained, TextStyle.CAPTION, width), width, Theme.WARNING);
        if (running) return card.bottom();
        y += texts + 8;
        ui.textFit(Ui.t("contest.minutes", minutes), TextStyle.LABEL, x, y + 16, width - 2 * ROLES - 12, Theme.TEXT);
        minutes = ui.slider("contest/minutes", new Rect(right - 2 * ROLES, y, 2 * ROLES, 32), minutes, 1, Contest.MAX_MINUTES);
        y += 42;
        ui.textFit(Ui.t("contest.size"), TextStyle.LABEL, x, y + 16, width - 2 * ROLES - 12, Theme.TEXT);
        String[] sizes = Arrays.stream(Contest.SIZES).mapToObj(blocks -> blocks + " × " + blocks).toArray(String[]::new);
        size = ui.segmented("contest/size", new Rect(right - 2 * ROLES, y, 2 * ROLES, 32), sizes, size);
        return card.bottom();
    }

    private static float settings(Ui ui, Rect area, float y, Room room) {
        List<Room.Removed> removed = room.removed();
        float width = area.w() - 2 * INSET;
        String[] explained = {text("role.builder.text"), text("role.guest.text")};
        float first = ROW + 4;
        for (String text : explained) first += ui.paragraphHeight(text, TextStyle.CAPTION, width);
        Rect card = new Rect(area.x(), y, area.w(), first + 8 + removed.size() * ROW);
        ui.card(card);
        float x = card.x() + INSET, right = card.right() - INSET;
        ui.textFit(text(Boolean.TRUE.equals(room.open()) ? "newcomers_code" : "newcomers"), TextStyle.LABEL, x, y + ROW / 2, width - ROLES - 12, Theme.TEXT);
        Role chosen = roles(ui, "room/newcomers", new Rect(right - ROLES, y + ROW / 2 - 16, ROLES, 32), room.newcomers());
        if (chosen != room.newcomers()) room.setNewcomers(chosen);
        float line = y + ROW + 4;
        for (String text : explained) {
            ui.paragraph(text, TextStyle.CAPTION, x, line, width, Theme.TEXT_SECONDARY);
            line += ui.paragraphHeight(text, TextStyle.CAPTION, width) + 2;
        }
        y += first + 8;
        String label = text("let_back");
        float button = ui.buttonWidth(label);
        for (Room.Removed account : removed) {
            ui.line(x, y, width);
            ui.textFit(text("removed", account.name()), TextStyle.LABEL, x, y + ROW / 2, width - button - 12, Theme.TEXT);
            if (ui.button("removed/" + account.uuid(), new Rect(right - button, y + ROW / 2 - 16, button, 32), label, Ui.ButtonStyle.NEUTRAL)) room.letBack(account.uuid());
            y += ROW;
        }
        return card.bottom();
    }

    @Override
    protected void footer(Ui ui, Rect area) {
        if (Room.current() != null) {
            String leave = text("leave");
            if (ui.button("room/leave", new Rect(area.x(), area.y(), ui.buttonWidth(leave), area.h()), leave, Ui.ButtonStyle.NEUTRAL)) Room.leave();
        }
        // Without a room the button above is the important one.
        doneButton(ui, area, Room.current() == null ? Ui.ButtonStyle.NEUTRAL : Ui.ButtonStyle.ACCENT);
    }

    /** The visit has ended, for example because the player was hurt. */
    @Override
    public void tick() {
        if (!CreativeMode.isActive()) client.setScreen(null);
    }

    @Override public void close() { client.setScreen(parent); }
}
