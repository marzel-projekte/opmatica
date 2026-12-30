package com.icecheat.opmatica.client.market;

import com.icecheat.opmatica.client.image.ImageTools;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Camera;
import com.icecheat.opmatica.client.view3d.Look;
import com.icecheat.opmatica.client.view3d.Scene;
import net.minecraft.block.BlockState;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Small pictures of the schematics of orders, seen from above one corner. They are made one after another, because
 * the blocks of a schematic may need a lot of memory.
 */
final class OrderCovers {
    private static final int WIDTH = 400, HEIGHT = 300;
    /** The picture is drawn larger and then made smaller, which leaves smooth edges. */
    private static final int DETAIL = 2;
    private static final int KEPT = 120;
    private static final float YAW = 145, PITCH = 28, FIELD_OF_VIEW = 45;
    /** How much of the picture the building fills. */
    private static final double FILL = 0.9;
    /** Every waiting tile asks once per frame, so the models are loaded in short steps with breaks in between. */
    private static final long LOOK_NANOS = 3_000_000L, LOOK_BREAK_NANOS = 10_000_000L;

    private static final class Job {
        final String file;
        final OrderStore.Download<OrderStore.Model> model;
        Look[] looks;
        int known = 1;
        long nextLooksAt = System.nanoTime();
        CompletableFuture<PixelImage> picture;

        Job(String file, OrderStore.Download<OrderStore.Model> model) {
            this.file = file;
            this.model = model;
        }
    }

    private final Map<String, OrderStore.Download<PixelImage>> covers = OrderStore.cache(KEPT);
    private Job job;

    /**
     * The picture of a schematic, which has no content yet while it is made. May be called in every frame.
     *
     * @param load starts loading the schematic
     */
    OrderStore.Download<PixelImage> get(String file, Function<BlockState, Look> lookSource,
                                        Supplier<OrderStore.Download<OrderStore.Model>> load) {
        OrderStore.Download<PixelImage> cover = covers.computeIfAbsent(file, id -> new OrderStore.Download<>());
        if (!cover.isLoading()) return cover;
        if (job == null) job = new Job(file, load.get());
        // A job continues although its own tile may not be visible any more.
        work(lookSource);
        return cover;
    }

    private void work(Function<BlockState, Look> lookSource) {
        if (job.model.isLoading()) return;
        if (job.model.content() == null) {
            finish(null, job.model.problem());
            return;
        }
        BlockGrid grid = job.model.content().blocks();
        if (job.picture == null) {
            if (!loadLooks(grid.palette(), lookSource)) return;
            Look[] looks = job.looks;
            job.picture = CompletableFuture.supplyAsync(() -> draw(grid, looks));
        } else if (job.picture.isDone()) {
            PixelImage picture = job.picture.isCompletedExceptionally() ? null : job.picture.join();
            finish(picture, picture == null ? "" : null);
        }
    }

    private void finish(PixelImage picture, String problem) {
        OrderStore.Download<PixelImage> cover = covers.get(job.file);
        if (cover != null) cover.finish(picture, problem);
        job = null;
    }

    /** Loads a few block models per step and returns true when all of them are there. */
    private boolean loadLooks(List<BlockState> palette, Function<BlockState, Look> lookSource) {
        if (job.looks == null) job.looks = new Look[palette.size()];
        long now = System.nanoTime();
        if (now - job.nextLooksAt < 0) return false;
        while (job.known < job.looks.length) {
            job.looks[job.known] = lookSource.apply(palette.get(job.known));
            job.known++;
            if (System.nanoTime() - now >= LOOK_NANOS) break;
        }
        job.nextLooksAt = System.nanoTime() + LOOK_BREAK_NANOS;
        return job.known >= job.looks.length;
    }

    private static PixelImage draw(BlockGrid grid, Look[] looks) {
        double x = grid.width / 2.0, y = grid.height / 2.0, z = grid.length / 2.0;
        Camera camera = Camera.orbit(x, y, z, distance(grid), YAW, PITCH, FIELD_OF_VIEW);
        Scene scene = new Scene(grid, looks, camera, 0, grid.height - 1, null, 0, false, false);
        return ImageTools.thumbnail(scene.render(WIDTH * DETAIL, HEIGHT * DETAIL), WIDTH);
    }

    /** The shortest distance from the middle at which every corner of the building is in the picture. */
    private static double distance(BlockGrid grid) {
        double aspect = WIDTH / (double) HEIGHT;
        // Far enough away for every corner to be in front of the camera.
        double far = 2.0 * (grid.width + grid.height + grid.length);
        Camera camera = Camera.orbit(0, 0, 0, far, YAW, PITCH, FIELD_OF_VIEW);
        double distance = 0;
        for (int corner = 0; corner < 8; corner++) {
            double[] point = camera.project(((corner & 1) - 0.5) * grid.width, ((corner >> 1 & 1) - 0.5) * grid.height,
                    ((corner >> 2) - 0.5) * grid.length, aspect);
            double side = Math.max(Math.abs(point[0]), Math.abs(point[1])) * point[2];
            // Moving closer changes the depth of the corner, but not how far it is from the middle of the picture.
            distance = Math.max(distance, side / FILL - (point[2] - far));
        }
        return distance;
    }

    /** Allows another attempt for pictures that could not be made. */
    void forgetFailed() { covers.values().removeIf(cover -> cover.problem() != null); }
    void forget(String file) { covers.remove(file); }
}
