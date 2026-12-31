package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.OnlineSection;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.text.Text;

import java.util.List;
import java.util.function.Supplier;

/** Asks once which requests OPMatica may send. Nothing is sent before the player has accepted a choice. */
public final class OnlineScreen extends WindowScreen {
    /** Lets the screen behind appear first. */
    private static final int DELAY_TICKS = 20;

    /** Closing it without an answer is enough for this start of the game. */
    private static boolean shown;
    private static int waited;

    /** The screen that follows. It may give null for the game itself. */
    private final Supplier<Screen> next;
    /** The choice so far. It comes back when the player closes this screen without accepting. */
    private final List<String> chosen = Online.chosenNames();

    private OnlineScreen(Supplier<Screen> next) {
        super(Text.translatable("opmatica.ui.online.title"));
        this.next = next;
        shown = true;
    }

    /** The given screen, or this one in front of it while the player has not accepted anything yet. */
    public static Screen before(Supplier<Screen> next) { return Online.isAccepted() ? next.get() : new OnlineScreen(next); }

    /** Opens by itself in the main menu, or in the world when another mod has replaced that menu. */
    public static void tick(MinecraftClient client) {
        if (shown || Online.isAccepted() && ConfigManager.getConfig().online.playersAsked) return;
        Screen current = client.currentScreen;
        boolean free = current instanceof TitleScreen || current == null && client.player != null;
        if (!free || client.getOverlay() != null) waited = 0;
        else if (++waited >= DELAY_TICKS) client.setScreen(new OnlineScreen(() -> current));
    }

    @Override
    protected float content(Ui ui, Rect area) {
        String intro = Ui.t(Online.isAccepted() ? "online.intro_players" : "online.intro");
        ui.paragraph(intro, TextStyle.BODY, area.x(), area.y() + 8, area.w(), Theme.TEXT_SECONDARY);
        float top = area.y() + ui.paragraphHeight(intro, TextStyle.BODY, area.w()) + 14;
        return OnlineSection.render(ui, new Rect(area.x(), top, area.w(), 0), () -> {});
    }

    @Override
    protected void footer(Ui ui, Rect area) {
        boolean all = true;
        for (Online.Service service : Online.Service.values()) all &= Online.isChosen(service);
        String every = Ui.t(all ? "online.none" : "online.all"), accept = Ui.t("online.accept");
        float everyWidth = ui.buttonWidth(every), acceptWidth = ui.buttonWidth(accept) + 24;
        if (ui.button("online/all", new Rect(area.x(), area.y(), everyWidth, area.h()), every, Ui.ButtonStyle.NEUTRAL)) {
            for (Online.Service service : Online.Service.values()) Online.choose(service, !all);
        }
        if (ui.button("online/accept", new Rect(area.right() - acceptWidth, area.y(), acceptWidth, area.h()), accept,
                Ui.ButtonStyle.ACCENT)) later(this::accept);
    }

    private void accept() {
        Online.accept();
        ConfigManager.getConfig().online.playersAsked = true;
        ConfigManager.save();
        OnlineSection.changed();
        client.setScreen(next.get());
    }

    /** Without an answer the player goes back to where this screen appeared, and everything stays as it was. */
    @Override
    public void close() {
        Online.restore(Online.isAccepted(), chosen);
        if (Online.isAccepted()) {
            ConfigManager.getConfig().online.playersAsked = true;
            ConfigManager.save();
        }
        client.setScreen(client.world == null ? new TitleScreen() : null);
    }
}
