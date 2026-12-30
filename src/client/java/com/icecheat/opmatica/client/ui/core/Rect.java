package com.icecheat.opmatica.client.ui.core;

/** A rectangle in layout points. */
public record Rect(float x, float y, float w, float h) {
    public float right() { return x + w; }
    public float bottom() { return y + h; }
    public float centerX() { return x + w / 2; }
    public float centerY() { return y + h / 2; }

    public Rect inset(float amount) {
        return new Rect(x + amount, y + amount, w - 2 * amount, h - 2 * amount);
    }

    public Rect intersection(Rect other) {
        float left = Math.max(x, other.x), top = Math.max(y, other.y);
        return new Rect(left, top, Math.max(0, Math.min(right(), other.right()) - left),
                Math.max(0, Math.min(bottom(), other.bottom()) - top));
    }

    public boolean contains(float px, float py) {
        return px >= x && px < right() && py >= y && py < bottom();
    }
}
