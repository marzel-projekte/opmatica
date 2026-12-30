package com.icecheat.opmatica.client.mapart;

import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.ImageTools;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The picture and all choices of the Mapart Studio. Everything is calculated on this computer in the background.
 * Used on the main thread only.
 */
public final class MapartProject {
    public static final int MAP_SIZE = 128;
    public static final int MAX_MAPS = 8;
    public static final int MAX_ZOOM = 800;
    /** Width of one point of the picture in blocks. */
    public static final List<Integer> DETAILS = List.of(1, 2, 4);
    public static final List<Integer> BACKGROUNDS = List.of(0xFFFFFFFF, 0xFF000000, 0xFF808080, 0xFF66A6FF);
    /** Pictures for the screen. Smaller ones are enlarged with sharp pixels. */
    private static final int SCREEN_SIZE = 1024;

    public enum Fit { CROP, WHOLE, STRETCH }
    public enum Problem { UNREADABLE, TOO_BIG }

    /** Section of the picture in its own pixels. */
    public record Frame(double x, double y, double width, double height) {}

    /**
     * What the current choices lead to.
     *
     * @param original  the picture in the size of the map art, before the colours were replaced
     * @param selection block per colour after leaving out blocks that are too new
     */
    public record Result(PixelImage original, PixelImage picture, MapartConverter.Result map, MapartBuilder plan, int[] selection,
                         Block supportBlock) {}

    // Choices
    public int mapsWide = 1, mapsHigh = 1;
    public int detail;
    public Fit fit = Fit.CROP;
    public int background;
    public int brightness = 100, contrast = 100, saturation = 100;
    public Dithering dithering = Dithering.FLOYD_STEINBERG;
    public boolean betterColors = true;
    public Staircase staircase = Staircase.FLAT;
    public Support support = Support.NEEDED;
    public int supportBlock;
    public int version;
    public final int[] selection;
    /** Centre of the section as part of the picture, and its size in percent of the largest possible one, inverted. */
    private double centerX = 0.5, centerY = 0.5;
    private int zoom = 100;

    private final MapartPalette palette;
    private final Executor worker;
    private final Executor mainThread;

    private PixelImage source, shown;
    private String name = "";
    private boolean loading;
    private int request;

    private Result result;
    private List<Object> calculated, running;
    private boolean creating;
    /** Choices whose preview the player does not want. */
    private List<Object> unwanted;
    /** Becomes true to stop the work that is running now. */
    private AtomicBoolean stopCalculating = new AtomicBoolean(), stopCreating = new AtomicBoolean();

    public MapartProject(MapartPalette palette, Executor worker, Executor mainThread) {
        this.palette = palette;
        this.worker = worker;
        this.mainThread = mainThread;
        version = palette.versions().size() - 1;
        selection = palette.preset(MapartPalette.Preset.CARPETS);
    }

    public MapartPalette palette() { return palette; }
    public boolean hasPicture() { return source != null; }
    public boolean isLoading() { return loading; }
    public String name() { return name; }
    /** The whole picture in a size for the screen. */
    public PixelImage shown() { return shown; }
    public int sourceWidth() { return source.width(); }
    public int sourceHeight() { return source.height(); }

    // ---- Picture ---------------------------------------------------------------------------------------------

    /** Loads a picture. Reports null when that worked. */
    public void open(Path file, Consumer<Problem> done) {
        int current = ++request;
        loading = true;
        worker.execute(() -> {
            PixelImage loaded = null, small = null;
            Problem problem = null;
            try {
                loaded = ImageLoader.read(file);
                small = ImageTools.thumbnail(loaded, SCREEN_SIZE);
            } catch (ImageLoader.TooBigException | OutOfMemoryError e) {
                problem = Problem.TOO_BIG;
            } catch (IOException | RuntimeException e) {
                problem = Problem.UNREADABLE;
            }
            PixelImage picture = loaded, thumbnail = small;
            Problem reported = problem;
            mainThread.execute(() -> {
                if (current != request) return;
                loading = false;
                if (reported == null) {
                    source = picture;
                    shown = thumbnail;
                    String full = file.getFileName().toString();
                    name = full.substring(0, full.lastIndexOf('.') > 0 ? full.lastIndexOf('.') : full.length());
                    centerX = centerY = 0.5;
                    zoom = 100;
                    result = null;
                }
                done.accept(reported);
            });
        });
    }

    public void removePicture() {
        cancel();
        unwanted = null;
        request++;
        loading = false;
        source = shown = null;
        result = null;
        calculated = null;
        name = "";
    }

    /** Number of maps whose shape comes closest to the picture, with the longer side as it is now. */
    public void matchShape() {
        double ratio = (double) source.width() / source.height();
        int longest = Math.max(mapsWide, mapsHigh);
        mapsWide = ratio >= 1 ? longest : Math.clamp(Math.round(longest * ratio), 1, MAX_MAPS);
        mapsHigh = ratio >= 1 ? Math.clamp(Math.round(longest / ratio), 1, MAX_MAPS) : longest;
    }

    // ---- Section ---------------------------------------------------------------------------------------------

    public int zoom() { return zoom; }

    public void setZoom(int percent) {
        zoom = Math.clamp(percent, 100, MAX_ZOOM);
        keepInside();
    }

    /** Moves the section by a part of the picture. */
    public void moveFrame(double x, double y) {
        centerX += x;
        centerY += y;
        keepInside();
    }

    private void keepInside() {
        Frame frame = frame();
        double halfX = frame.width() / source.width() / 2, halfY = frame.height() / source.height() / 2;
        centerX = Math.clamp(centerX, halfX, Math.max(halfX, 1 - halfX));
        centerY = Math.clamp(centerY, halfY, Math.max(halfY, 1 - halfY));
    }

    /** The part of the picture that becomes the map art. It reaches beyond the picture when all of it has to be visible. */
    public Frame frame() {
        double w = source.width(), h = source.height(), ratio = (double) mapsWide / mapsHigh;
        return switch (fit) {
            case STRETCH -> new Frame(0, 0, w, h);
            case WHOLE -> {
                double width = Math.max(w, h * ratio), height = width / ratio;
                yield new Frame((w - width) / 2, (h - height) / 2, width, height);
            }
            case CROP -> {
                double width = Math.min(w, h * ratio) * 100 / zoom, height = width / ratio;
                double x = Math.clamp(centerX * w - width / 2, 0, Math.max(0, w - width));
                double y = Math.clamp(centerY * h - height / 2, 0, Math.max(0, h - height));
                yield new Frame(x, y, width, height);
            }
        };
    }

    // ---- Live preview ----------------------------------------------------------------------------------------

    /** The newest finished preview, or null. It may still show earlier choices for a moment. */
    public Result result() { return result; }
    /** True when the preview matches the current choices. */
    public boolean isCurrent() { return result != null && choices().equals(calculated); }

    /** True while a preview is calculated or a schematic is created. */
    public boolean isWorking() { return creating || running != null && !stopCalculating.get(); }
    /** True when the player has stopped the preview of the current choices. */
    public boolean isStopped() { return unwanted != null && choices().equals(unwanted); }

    /** Stops everything that is running. The preview only starts again after {@link #resume} or with other choices. */
    public void cancel() {
        if (creating) {
            stopCreating.set(true);
            creating = false;
        }
        if (running != null) {
            stopCalculating.set(true);
            unwanted = choices();
        }
    }

    public void resume() { unwanted = null; }

    private List<Object> choices() {
        return Arrays.asList(request, mapsWide, mapsHigh, detail, frame(), background, brightness, contrast, saturation, dithering,
                betterColors, staircase, support, supportBlock, version, Arrays.stream(selection).boxed().toList());
    }

    /** Starts a new preview when something has changed. Called once per frame while the studio is open. */
    public void update() {
        if (source == null || running != null) return;
        List<Object> wanted = choices();
        if (wanted.equals(calculated) || wanted.equals(unwanted)) return;
        running = wanted;
        unwanted = null;
        AtomicBoolean stop = stopCalculating = new AtomicBoolean();
        // Everything the background needs is read now, because the choices may change meanwhile.
        PixelImage picture = source;
        Frame frame = frame();
        int width = mapsWide * MAP_SIZE, height = mapsHigh * MAP_SIZE, dot = DETAILS.get(detail), behind = BACKGROUNDS.get(background);
        int light = brightness, contrasted = contrast, colorful = saturation, started = request;
        int[] blocks = palette.adapt(selection, version);
        Dithering dither = dithering;
        boolean better = betterColors;
        Staircase stairs = staircase;
        Support supports = support;
        Block below = MapartPalette.supportBlocks().get(supportBlock);
        worker.execute(() -> {
            Result finished = null;
            try {
                PixelImage scaled = ImageTools.adjust(ImageTools.scale(picture, frame.x(), frame.y(), frame.width(), frame.height(),
                        width / dot, height / dot, behind), light, contrasted, colorful);
                finished = calculate(scaled, dot, blocks, stairs, dither, better, supports, below, stop::get);
            } catch (RuntimeException | OutOfMemoryError e) {
                // Without a result the page asks for other settings.
            }
            Result ready = finished;
            mainThread.execute(() -> {
                running = null;
                if (started != request || source == null || stop.get()) return;
                result = ready;
                calculated = wanted;
            });
        });
    }

    private Result calculate(PixelImage scaled, int dot, int[] blocks, Staircase stairs, Dithering dither, boolean better,
                             Support supports, Block below, BooleanSupplier cancelled) {
        MapartConverter.Result map = MapartConverter.convert(scaled, palette.entries(), blocks, stairs, dither, better, cancelled);
        if (map == null) return null;
        map = map.enlarge(dot);
        MapartBuilder plan = MapartBuilder.plan(map, palette.entries(), blocks, stairs, supports, cancelled);
        if (plan == null) return null;
        return new Result(forScreen(scaled), forScreen(map.picture()), map, plan, blocks, below);
    }

    private static PixelImage forScreen(PixelImage image) {
        return ImageTools.enlarge(image, SCREEN_SIZE / Math.max(image.width(), image.height()));
    }

    // ---- Schematic -------------------------------------------------------------------------------------------

    public boolean isCreating() { return creating; }

    /** Builds the schematic of the current preview. Reports null when there is not enough memory. */
    public void create(String author, Consumer<SchematicDocument> done) {
        if (creating || result == null) return;
        creating = true;
        AtomicBoolean stop = stopCreating = new AtomicBoolean();
        Result chosen = result;
        worker.execute(() -> {
            SchematicDocument document = null;
            try {
                BlockGrid grid = chosen.plan().build(chosen.supportBlock().getDefaultState(), stop::get);
                if (grid != null) document = new SchematicDocument(grid, BlockPos.ORIGIN, new HashMap<>(), new ArrayList<>(), author, "Mapart");
            } catch (RuntimeException | OutOfMemoryError e) {
                // Reported as null.
            }
            SchematicDocument built = document;
            mainThread.execute(() -> {
                // Cancelled, and perhaps another one has begun since then.
                if (stop.get()) return;
                creating = false;
                done.accept(built);
            });
        });
    }
}
