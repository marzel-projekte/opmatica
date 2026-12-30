package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Layout shared by the forms of the map market: maps on the left and fields on the right, or below each other. */
final class MarketForm {
    private static final float FIELD_WIDTH = 300;
    private static final float COLUMN_GAP = 28;
    /** Height of a labelled control. */
    static final float ROW = 60;
    /** Enough for the highest price with separators and a dollar sign. */
    static final int PRICE_LENGTH = 24;

    private static final Pattern PRICE = Pattern.compile("(\\d[\\d., ]*?) ?(k|tsd|m|mio|b|mrd|t|bio)? ?\\$?");
    /** Digits in groups of three, like 1.500.000 or 1,500,000. */
    private static final Pattern GROUPED = Pattern.compile("\\d{1,3}([., ])\\d{3}(\\1\\d{3})*");
    private static final Pattern DECIMAL = Pattern.compile("\\d+([.,]\\d+)?");

    /** @param beside true when both columns are next to each other */
    record Columns(float leftWidth, float rightX, float rightWidth, boolean beside) {}

    static Columns columns(Rect area) {
        float left = area.w() - FIELD_WIDTH - COLUMN_GAP;
        if (left < 250) return new Columns(area.w(), area.x(), area.w(), false);
        float right = Math.max(FIELD_WIDTH, area.w() * 0.46F);
        return new Columns(area.w() - right - COLUMN_GAP, area.right() - right, right, true);
    }

    /** Draws the name of a control and returns the place for the control itself. */
    static Rect labelled(Ui ui, String label, float x, float y, float width) {
        ui.textFit(label, TextStyle.CAPTION, x + 2, y + 8, width - 4, Theme.TEXT_SECONDARY);
        return new Rect(x, y + 19, width, 32);
    }

    static void field(Ui ui, String id, String label, float x, float y, float width, TextField field, String placeholder) {
        ui.textField(id, labelled(ui, label, x, y, width), field, null, placeholder);
    }

    /** A field for a price. What an abbreviation stands for is shown above it, so that nobody offers the wrong amount. */
    static void priceField(Ui ui, String id, String label, float x, float y, float width, TextField field, String placeholder) {
        long price = price(field, -1);
        float space = width;
        if (price >= 0 && !field.text().strip().equals(String.valueOf(price))) {
            String amount = "= " + MarketPage.money(price);
            ui.textRight(amount, TextStyle.CAPTION, x + width - 2, y + 8, ui.accent().light());
            space -= ui.textWidth(amount, TextStyle.CAPTION) + 8;
        }
        ui.textFit(label, TextStyle.CAPTION, x + 2, y + 8, Math.max(0, space - 4), Theme.TEXT_SECONDARY);
        ui.textField(id, new Rect(x, y + 19, width, 32), field, null, placeholder);
    }

    /** The button at the end of a form with the reason above it when it cannot be used. Returns the used height. */
    static float submit(Ui ui, String id, String label, String problem, boolean enabled, float x, float y, float width, Runnable action) {
        float top = y;
        if (problem != null) y += ui.paragraph(problem, TextStyle.BODY, x, y + 8, width, Theme.WARNING) + 10;
        Rect button = new Rect(x, y, width, 40);
        if (enabled) {
            if (ui.button(id, button, label, Ui.ButtonStyle.ACCENT)) action.run();
        } else {
            ui.rounded(button, 9, Theme.CONTROL);
            ui.textCentered(label, TextStyle.LABEL, button.centerX(), button.centerY(), width - 20, Theme.TEXT_SECONDARY);
        }
        return button.bottom() - top;
    }

    /** Returns -1 when the text is not a whole number between the limits. */
    static long number(TextField field, long min, long max, long whenEmpty) {
        String text = field.text().strip();
        if (text.isEmpty()) return whenEmpty;
        try {
            long value = Long.parseLong(text);
            return value < min || value > max ? -1 : value;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Returns -1 when the text is not a price that the market accepts. */
    static long price(TextField field, long whenEmpty) {
        String text = field.text().strip();
        if (text.isEmpty()) return whenEmpty;
        long price = parsePrice(text);
        return price > MarketStore.MAX_PRICE ? -1 : price;
    }

    /**
     * Reads prices like 25000, 25.000, 25k or 1,5m. Without an abbreviation points and commas only separate groups of
     * three digits, before one a single point or comma begins the decimal places.
     *
     * @return -1 when the text is not a whole amount
     */
    static long parsePrice(String text) {
        Matcher price = PRICE.matcher(text.strip().toLowerCase(Locale.ROOT));
        if (!price.matches()) return -1;
        String digits = price.group(1).strip(), unit = price.group(2);
        if (unit != null && DECIMAL.matcher(digits).matches()) digits = digits.replace(',', '.');
        else if (GROUPED.matcher(digits).matches()) digits = digits.replaceAll("[., ]", "");
        else if (!digits.chars().allMatch(c -> c >= '0' && c <= '9')) return -1;
        int zeros = switch (unit) {
            case null -> 0;
            case "k", "tsd" -> 3;
            case "m", "mio" -> 6;
            case "b", "mrd" -> 9;
            default -> 12;
        };
        try {
            return new BigDecimal(digits).movePointRight(zeros).longValueExact();
        } catch (ArithmeticException e) {
            // Less than one dollar is left over, or the amount is far too high.
            return -1;
        }
    }

    private MarketForm() {}
}
