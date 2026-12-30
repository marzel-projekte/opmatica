package com.icecheat.opmatica.client.palette;

/**
 * A colour as the eye sees it: the same distance looks equally different everywhere. This is Oklab with doubled colour
 * axes, because Oklab itself rates differences in colour too low compared with differences in brightness.
 *
 * @param light brightness from 0 to 1
 * @param green from green to red
 * @param blue  from blue to yellow
 */
public record Tone(float light, float green, float blue) {
    private static final float AXES = 2;
    private static final float[] LINEAR = new float[256];

    static {
        for (int i = 0; i < 256; i++) {
            float value = i / 255F;
            LINEAR[i] = value <= 0.04045F ? value / 12.92F : (float) Math.pow((value + 0.055F) / 1.055F, 2.4);
        }
    }

    /** Amount of light of a colour channel from 0 to 255. Only light may be averaged, not the channel itself. */
    static float linear(int channel) { return LINEAR[channel]; }

    public static Tone of(int color) {
        return ofLinear(linear(color >> 16 & 0xFF), linear(color >> 8 & 0xFF), linear(color & 0xFF));
    }

    static Tone ofLinear(float red, float green, float blue) {
        float l = (float) Math.cbrt(0.4122214708F * red + 0.5363325363F * green + 0.0514459929F * blue);
        float m = (float) Math.cbrt(0.2119034982F * red + 0.6806995451F * green + 0.1073969566F * blue);
        float s = (float) Math.cbrt(0.0883024619F * red + 0.2817188376F * green + 0.6299787005F * blue);
        return new Tone(0.2104542553F * l + 0.7936177850F * m - 0.0040720468F * s,
                AXES * (1.9779984951F * l - 2.4285922050F * m + 0.4505937099F * s),
                AXES * (0.0259040371F * l + 0.7827717662F * m - 0.8086757660F * s));
    }

    public float distance(Tone other) {
        float dl = light - other.light, dg = green - other.green, db = blue - other.blue;
        return (float) Math.sqrt(dl * dl + dg * dg + db * db);
    }

    public Tone mix(Tone other, float amount) {
        return new Tone(light + (other.light - light) * amount, green + (other.green - green) * amount, blue + (other.blue - blue) * amount);
    }

    /** How colourful this is. Grey is 0. */
    public float strength() { return (float) Math.hypot(green, blue); }

    public Tone lighter(float amount) { return new Tone(Math.clamp(light + amount, 0, 1), green, blue); }

    /** The opposite colour, or the opposite brightness of something grey. */
    public Tone opposite() {
        return strength() > 0.06F ? new Tone(light, -green, -blue) : new Tone(light > 0.55F ? light - 0.5F : light + 0.5F, green, blue);
    }
}
