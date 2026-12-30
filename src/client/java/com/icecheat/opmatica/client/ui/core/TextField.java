package com.icecheat.opmatica.client.ui.core;

/** Content, cursor and selection of a text field. Drawn and focused by {@link Ui#textField} or {@link Ui#textArea}. */
public final class TextField {
    public enum Action { LEFT, RIGHT, UP, DOWN, HOME, END, BACKSPACE, DELETE, SELECT_ALL, COPY, CUT, PASTE, SUBMIT }

    /** Access to the clipboard of the operating system. */
    public interface Clipboard {
        String read();
        void write(String text);
    }

    private final int maxLength;
    private final boolean multiline;
    private String text = "";
    private int cursor;
    private int anchor;
    private boolean submitted;
    /** First visible position in points, kept by Ui so that the cursor stays in view. */
    float scroll;
    /** Lines the cursor should move down. Only Ui knows where the lines are. */
    int lineSteps;
    boolean lineStepsSelect;
    /** Cursor position for which {@link #scroll} was chosen. */
    int scrolledTo = -1;

    public TextField(int maxLength) { this(maxLength, false); }

    /** @param multiline the enter key begins a new line. Needs {@link Ui#textArea}. */
    public TextField(int maxLength, boolean multiline) {
        this.maxLength = maxLength;
        this.multiline = multiline;
    }

    public String text() { return text; }
    public int cursor() { return cursor; }
    public int selectionStart() { return Math.min(cursor, anchor); }
    public int selectionEnd() { return Math.max(cursor, anchor); }

    /** Replaces the content and selects all of it. */
    public void set(String value) {
        text = clean(value.replace("\r\n", "\n"), maxLength);
        anchor = 0;
        cursor = text.length();
        scroll = 0;
        scrolledTo = cursor;
    }

    public void type(String input) {
        String before = text.substring(0, selectionStart()), after = text.substring(selectionEnd());
        String added = clean(input.replace("\r\n", "\n"), maxLength - before.length() - after.length());
        text = before + added + after;
        cursor = anchor = before.length() + added.length();
    }

    public void apply(Action action, boolean keepSelection, Clipboard clipboard) {
        boolean selected = cursor != anchor;
        switch (action) {
            case LEFT -> moveTo(selected && !keepSelection ? selectionStart() : previous(), keepSelection);
            case RIGHT -> moveTo(selected && !keepSelection ? selectionEnd() : next(), keepSelection);
            case UP, DOWN -> {
                if (!multiline) return;
                lineSteps += action == Action.UP ? -1 : 1;
                lineStepsSelect = keepSelection;
            }
            case HOME -> moveTo(cursor == 0 ? 0 : text.lastIndexOf('\n', cursor - 1) + 1, keepSelection);
            case END -> {
                int end = text.indexOf('\n', cursor);
                moveTo(end < 0 ? text.length() : end, keepSelection);
            }
            case BACKSPACE -> {
                if (!selected) anchor = previous();
                type("");
            }
            case DELETE -> {
                if (!selected) anchor = next();
                type("");
            }
            case SELECT_ALL -> {
                anchor = 0;
                cursor = text.length();
            }
            case COPY, CUT -> {
                if (!selected) return;
                clipboard.write(text.substring(selectionStart(), selectionEnd()));
                if (action == Action.CUT) type("");
            }
            case PASTE -> type(clipboard.read());
            case SUBMIT -> {
                if (multiline) type("\n");
                else submitted = true;
            }
        }
    }

    void moveTo(int position, boolean keepSelection) {
        cursor = Math.clamp(position, 0, text.length());
        if (!keepSelection) anchor = cursor;
    }

    /** True once after the enter key was pressed. */
    boolean takeSubmitted() {
        boolean result = submitted;
        submitted = false;
        return result;
    }

    private int previous() { return cursor == 0 ? 0 : text.offsetByCodePoints(cursor, -1); }
    private int next() { return cursor == text.length() ? cursor : text.offsetByCodePoints(cursor, 1); }

    private String clean(String input, int limit) {
        StringBuilder result = new StringBuilder();
        input.codePoints().filter(c -> c >= 32 && c != 127 || c == '\n' && multiline).forEach(c -> {
            if (result.length() + Character.charCount(c) <= limit) result.appendCodePoint(c);
        });
        return result.toString();
    }
}
