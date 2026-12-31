package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.config.ConfigData.KnownRoom;
import com.icecheat.opmatica.client.player.PlayerAccess;
import com.icecheat.opmatica.client.player.PlayerMode;
import com.icecheat.opmatica.client.player.Standing;
import com.icecheat.opmatica.client.together.KnownRooms;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Scene;
import com.icecheat.opmatica.client.update.WorldEditDownload;
import com.icecheat.opmatica.client.worldedit.WorldEditSupport;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;

/**
 * Starts creative mode inside the schematic, which happens on this computer only, or a visit in the world where the server allows
 * teleporting. The second one asks for a confirmation first.
 */
public final class PlayerPage extends WorkspacePage {
    private final ScenePane pane = new ScenePane("player");
    private final Joining joining;
    private BlockGrid chosenIn;
    private BlockPos chosen;
    private boolean inWorld;

    public PlayerPage(HubHost host, Overlay overlay, LibraryPage library) {
        super(host, overlay, library);
        joining = new Joining(host, overlay);
    }

    @Override public String id() { return "player"; }
    @Override public Icon icon() { return Icon.PERSON; }
    @Override boolean canClose() { return host.playerMode().state() == PlayerMode.State.OFF; }

    private void update(PlayerMode mode) {
        PlayerMode.Event event = mode.update();
        if (event == null) return;
        overlay.notice(Ui.t("player.event." + event.name().toLowerCase(Locale.ROOT)),
                event == PlayerMode.Event.ARRIVED || event == PlayerMode.Event.RETURNED);
    }

    @Override
    float renderSchematic(Ui ui, Rect area, Workspace workspace) {
        PlayerMode mode = host.playerMode();
        update(mode);
        return switch (mode.state()) {
            case OFF -> renderChoice(ui, area, workspace, mode);
            case TRAVELLING, IN_WORLD, RETURNING -> renderInWorld(ui, area, workspace, mode);
        };
    }

    // ---- Building together -----------------------------------------------------------------------------------

    @Override
    float renderAbovePicker(Ui ui, float x, float y, float width) { return joining(ui, x, y, Math.min(width, 320)) + 12; }

    /** A button to enter the room of somebody else, or how far that is. Returns the used height. */
    private float joining(Ui ui, float x, float y, float width) {
        // Already inside of one.
        if (Room.current() != null && !Room.isJoining()) return 0;
        if (Room.isJoining()) return joining.renderProgress(ui, x, y, width);
        if (ui.actionButton("player/join", new Rect(x, y, width, 34), Icon.USER, Ui.t("together.join"), true)) joining.askForCode();
        return 34;
    }

    // ---- Choosing a place ------------------------------------------------------------------------------------

    private float renderChoice(Ui ui, Rect area, Workspace workspace, PlayerMode mode) {
        Split split = split(area);
        BlockPos place = choosePlace(ui, split.pane(), workspace);

        Rect panel = split.panel();
        float x = panel.x(), y = panel.y(), width = panel.w();
        y += layerControls(ui, id(), x, y, width, workspace) + 16;
        y = positionCard(ui, x, y, width, place, mode.player().position()) + 16;

        HubHost.Placement placement = host.placement(workspace.info());
        boolean teleport = placement != null && mode.player().canTeleport();
        if (!teleport) inWorld = false;
        int kind = ui.segmented("player/kind", new Rect(x, y, width, 30),
                new String[]{Ui.t("creative.title"), Ui.t("player.kind.world")}, inWorld ? 1 : 0);
        inWorld = kind == 1 && teleport;
        if (kind == 1 && !teleport) overlay.notice(Ui.t(placement == null ? "player.not_placed" : "player.no_permission"), false);
        y += 46;
        String explanation = Ui.t(inWorld ? "player.world_text" : "creative.text");
        y += ui.paragraph(explanation, TextStyle.BODY, x + 2, y, width - 4, Theme.TEXT_SECONDARY) + 6;
        if (!inWorld) {
            y = worldEdit(ui, x, y, width);
        }

        String problem = null;
        if (mode.player().position() == null) problem = "player.no_world";
        else if (!inWorld && workspace.materials().isEmpty()) problem = "creative.empty";
        else if (inWorld && place == null) problem = "player.choose_first";
        else if (inWorld) {
            PlayerAccess.Landing landing = mode.player().check(placement.toWorld(place.add(workspace.editor().document().offset())));
            if (landing != PlayerAccess.Landing.SAFE) problem = "player.landing." + landing.name().toLowerCase(Locale.ROOT);
        }
        if (!inWorld) {
            if (problem == null && Room.current() == null) {
                KnownRoom room = KnownRooms.ofFile(workspace.info().path().toString());
                if (room != null) {
                    if (ui.actionButton("player/room", new Rect(x, y, width, 34), Icon.USER, Ui.t("together.go_on", room.code), true)) joining.enter(room.code);
                    y += 40;
                }
                if (ui.actionButton("player/together", new Rect(x, y, width, 34), Icon.PLUS, Ui.t(room == null ? "together.start" : "together.start_new"), true)) {
                    BlockPos start = place;
                    joining.whenAllowed(() -> confirmCreative(start, true));
                }
                y += 40;
            }
            y += joining(ui, x, y, width) + 12;
        }
        boolean hint = problem == null && !inWorld && place == null;
        if (hint) y += ui.paragraph(Ui.t("creative.place_hint"), TextStyle.CAPTION, x + 2, y, width - 4, Theme.TEXT_SECONDARY) + 2;
        // In a low window the button moves below the texts, and the page scrolls.
        Rect enter = new Rect(x, Math.max(panel.bottom() - 40, y), width, 38);
        if (problem != null) {
            ui.paragraph(Ui.t(problem), TextStyle.BODY, x + 2, y + 4, width - 4, Theme.WARNING);
        } else if (inWorld) {
            if (ui.button("player/enter", enter, Ui.t("player.enter"), Ui.ButtonStyle.ACCENT)) confirm(workspace, mode, place, placement);
        } else {
            if (ui.button("player/enter", enter, Ui.t("creative.start"), Ui.ButtonStyle.ACCENT)) confirmCreative(place, false);
        }
        return Math.max(split.height(), enter.bottom() - area.y());
    }

    /** Says whether WorldEdit can be used, with a button to install it when it is missing. Returns where to go on. */
    private static float worldEdit(Ui ui, float x, float y, float width) {
        WorldEditDownload.State download = WorldEditDownload.state();
        String text = WorldEditSupport.isUnusable() ? "creative.worldedit.unusable"
                : WorldEditSupport.isInstalled() ? "creative.worldedit.ready"
                : switch (download) {
                    case NONE -> WorldEditDownload.isPossible() ? "creative.worldedit.offer" : "creative.worldedit.missing";
                    case LOADING -> "worldedit.loading";
                    case RESTART -> "worldedit.installed";
                    case FAILED -> "worldedit.failed";
                };
        y += ui.paragraph(Ui.t(text), TextStyle.CAPTION, x + 2, y, width - 4, Theme.TEXT_SECONDARY) + 6;
        boolean open = download == WorldEditDownload.State.NONE || download == WorldEditDownload.State.FAILED;
        if (!open || !WorldEditDownload.isPossible()) return y;
        if (ui.button("player/worldedit", new Rect(x, y - 6, width, 30), Ui.t("worldedit.install"), Ui.ButtonStyle.NEUTRAL)) {
            WorldEditDownload.start();
        }
        return y + 38;
    }

    private BlockPos choosePlace(Ui ui, Rect area, Workspace workspace) {
        BlockGrid grid = workspace.grid();
        if (chosenIn != grid || chosen != null && !Standing.canStand(grid, chosen)) chosen = null;
        chosenIn = grid;
        Scene.Area marked = chosen == null ? null
                : new Scene.Area(chosen.getX(), chosen.getY(), chosen.getZ(), chosen.getX(), chosen.getY() + 1, chosen.getZ());
        Scene.Hit hit = pane.render(ui, area, workspace, marked);
        if (hit != null) {
            BlockPos found = Standing.findPlace(grid, hit.x(), hit.y(), hit.z());
            if (found == null) overlay.notice(Ui.t("player.no_room"), false);
            else chosen = found;
        }
        return chosen;
    }

    /** Goes back to where the player was before the game ended. */
    public void goOn(BlockPos place) { confirmCreative(place, false); }

    /** The character stays in the world without anyone watching it, so the player has to agree first. */
    private void confirmCreative(BlockPos place, boolean together) {
        overlay.show(new Overlay.Dialog(Ui.t("creative.confirm_title"),
                (together ? Ui.t("together.copy_warning") + " " : "") + Ui.t("creative.confirm_text"), Ui.t("creative.start"), false,
                null, Ui.t("player.confirm_check"), ignored -> {
            if (together) host.startTogether(place);
            else host.startCreative(place);
            return null;
        }));
    }

    private void confirm(Workspace workspace, PlayerMode mode, BlockPos place, HubHost.Placement placement) {
        overlay.show(new Overlay.Dialog(Ui.t("player.confirm_title"), Ui.t("player.confirm_text"), Ui.t("player.enter"), false,
                null, Ui.t("player.confirm_check"), ignored -> {
            // The world may have changed while the dialog was open, so everything is checked once more.
            boolean started = placement.equals(host.placement(workspace.info()))
                    && mode.startTravelling(placement.toWorld(place.add(workspace.editor().document().offset())));
            return started ? null : Ui.t("player.changed");
        }));
    }

    private static float positionCard(Ui ui, float x, float y, float width, BlockPos place, Vec3d current) {
        Rect card = new Rect(x, y, width, 76);
        ui.card(card);
        row(ui, card, card.y() + 23, "player.chosen", place == null ? "–" : place.getX() + ", " + place.getY() + ", " + place.getZ());
        ui.line(card.x() + 14, card.centerY(), card.w() - 28);
        row(ui, card, card.bottom() - 22, "player.current", text(current));
        return card.bottom();
    }

    private static void row(Ui ui, Rect card, float y, String label, String value) {
        ui.text(Ui.t(label), TextStyle.BODY, card.x() + 14, y, Theme.TEXT_SECONDARY);
        ui.textRight(value, TextStyle.LABEL, card.right() - 14, y, Theme.TEXT);
    }

    private static String text(Vec3d position) {
        if (position == null) return "–";
        BlockPos block = BlockPos.ofFloored(position);
        return block.getX() + ", " + block.getY() + ", " + block.getZ();
    }

    // ---- In the world ----------------------------------------------------------------------------------------

    private float renderInWorld(Ui ui, Rect area, Workspace workspace, PlayerMode mode) {
        Split split = split(area);
        BlockPos place = choosePlace(ui, split.pane(), workspace);
        Rect panel = split.panel();
        float x = panel.x(), y = panel.y(), width = panel.w();
        ui.text(Ui.t(mode.state() == PlayerMode.State.IN_WORLD ? "player.active" : "player.waiting"), TextStyle.HEADLINE, x + 2, y + 10, Theme.TEXT);
        y += 30;
        Rect card = new Rect(x, y, width, 76);
        ui.card(card);
        row(ui, card, card.y() + 23, "player.current", text(mode.player().position()));
        ui.line(card.x() + 14, card.centerY(), card.w() - 28);
        row(ui, card, card.bottom() - 22, "player.saved_short", text(mode.saved() == null ? null : mode.saved().position()));
        y = card.bottom() + 16;
        if (mode.state() != PlayerMode.State.IN_WORLD) return split.height();

        HubHost.Placement placement = host.placement(workspace.info());
        BlockPos target = place == null || placement == null ? null
                : placement.toWorld(place.add(workspace.editor().document().offset()));
        PlayerAccess.Landing landing = target == null ? null : mode.player().check(target);
        String hint = target == null ? "player.move_hint" : landing == PlayerAccess.Landing.SAFE ? null
                : "player.landing." + landing.name().toLowerCase(Locale.ROOT);
        if (hint != null) {
            ui.paragraph(Ui.t(hint), TextStyle.BODY, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY);
        } else if (ui.actionButton("player/move", new Rect(x, y, width, 34), Icon.PERSON, Ui.t("player.move"), mode.player().canTeleport())) {
            overlay.show(new Overlay.Dialog(Ui.t("player.move"), Ui.t("player.move_text", text(Vec3d.of(target))), Ui.t("player.move"),
                    false, null, ignored -> mode.startTravelling(target) ? null : Ui.t("player.changed")));
        }

        float bottom = panel.bottom();
        if (ui.actionButton("player/stay", new Rect(x, bottom - 82, width, 34), null, Ui.t("player.stay"), true)) mode.end();
        if (mode.canReturn()) {
            if (ui.button("player/back", new Rect(x, bottom - 38, width, 38), Ui.t("player.back"), Ui.ButtonStyle.ACCENT)) mode.goBack();
        } else {
            ui.paragraph(Ui.t("player.cannot_return"), TextStyle.CAPTION, x + 2, bottom - 28, width - 4, Theme.WARNING);
        }
        return split.height();
    }
}
