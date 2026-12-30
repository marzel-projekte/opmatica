package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.beta.BetaKey;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

import java.net.URI;

/** Asks for the beta key. Without a valid one this is all that OPMatica shows. */
public final class BetaScreen extends WindowScreen {
    /** Lets the screen behind appear first. */
    private static final int DELAY_TICKS = 20;

    private static final URI KEYS_PAGE = URI.create("https://modrinth.com/mod/opmatica");

    /** It opens by itself only once for each start of the game. */
    private static boolean shown;
    private static int waited;

    private final Screen parent;
    private final TextField key = new TextField(40);

    private BetaScreen(Screen parent) {
        super(Text.translatable("opmatica.ui.beta.title"));
        this.parent = parent;
        shown = true;
        // After a long time without internet the stored key only has to be confirmed again.
        key.set(ConfigManager.getConfig().beta.key);
        ui.focus("beta/key");
    }

    /** Opens by itself in the main menu or in the world, and later with the key for the menu of OPMatica. */
    public static void tick(MinecraftClient client) {
        if (BetaKey.isActive()) return;
        boolean wanted = false;
        while (OPMaticaClient.OPEN_KEY.wasPressed()) wanted = true;
        // What was pressed without a beta key must not happen after redeeming one.
        for (KeyBinding other : OPMaticaClient.keyBindings()) while (other.wasPressed()) continue;
        Screen current = client.currentScreen;
        boolean inWorld = current == null && client.player != null;
        if (wanted && inWorld) client.setScreen(new BetaScreen(null));
        if (shown || BetaKey.isChecking()) return;
        if (!inWorld && !(current instanceof TitleScreen) || client.getOverlay() != null) waited = 0;
        else if (++waited >= DELAY_TICKS) client.setScreen(new BetaScreen(current));
    }

    @Override
    protected float content(Ui ui, Rect area) {
        String intro = Ui.t("beta.intro"), privacy = Ui.t("beta.privacy");
        ui.paragraph(intro, TextStyle.BODY, area.x(), area.y() + 8, area.w(), Theme.TEXT_SECONDARY);
        float y = area.y() + ui.paragraphHeight(intro, TextStyle.BODY, area.w()) + 14;
        String page = Ui.t("beta.get_key");
        if (ui.button("beta/get_key", new Rect(area.x(), y, ui.buttonWidth(page), 32), page, Ui.ButtonStyle.NEUTRAL)) {
            Util.getOperatingSystem().open(KEYS_PAGE);
        }
        y += 32 + 14;
        if (ui.textField("beta/key", new Rect(area.x(), y, area.w(), 38), key, null, "OPM-XXXX-XXXX-XXXX")) BetaKey.redeem(key.text());
        y += 38 + 14;
        String message = BetaKey.isChecking() ? Ui.t("beta.checking") : BetaKey.problem();
        if (message != null) {
            ui.paragraph(message, TextStyle.BODY, area.x(), y + 8, area.w(), BetaKey.isChecking() ? Theme.TEXT_SECONDARY : Theme.WARNING);
            y += ui.paragraphHeight(message, TextStyle.BODY, area.w()) + 10;
        }
        ui.paragraph(privacy, TextStyle.CAPTION, area.x(), y + 6, area.w(), Theme.TEXT_SECONDARY);
        return y + ui.paragraphHeight(privacy, TextStyle.CAPTION, area.w());
    }

    @Override
    protected void footer(Ui ui, Rect area) {
        String later = Ui.t("beta.later"), redeem = Ui.t("beta.redeem");
        float laterWidth = ui.buttonWidth(later), redeemWidth = ui.buttonWidth(redeem) + 24;
        if (ui.button("beta/later", new Rect(area.x(), area.y(), laterWidth, area.h()), later, Ui.ButtonStyle.NEUTRAL)) later(this::close);
        if (ui.button("beta/redeem", new Rect(area.right() - redeemWidth, area.y(), redeemWidth, area.h()), redeem,
                Ui.ButtonStyle.ACCENT)) BetaKey.redeem(key.text());
    }

    @Override
    public void tick() {
        if (!BetaKey.isActive()) return;
        if (client.player != null) OPMaticaScreen.open();
        else close();
    }

    @Override
    public void close() { client.setScreen(parent); }
}
