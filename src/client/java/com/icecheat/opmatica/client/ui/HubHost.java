package com.icecheat.opmatica.client.ui;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.mapart.MapartProject;
import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.market.OrderStore;
import com.icecheat.opmatica.client.palette.PaletteStudio;
import com.icecheat.opmatica.client.player.PlayerMode;
import com.icecheat.opmatica.client.plot.Citybuild;
import com.icecheat.opmatica.client.plot.PlotPlan;
import com.icecheat.opmatica.client.plot.PlotScans;
import net.minecraft.block.Block;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Everything the interface needs from the running game. Keeps the pages free of screen and client handling. */
public interface HubHost {
    /** Where a schematic stands in the world. */
    record Placement(BlockPos origin, BlockRotation rotation, BlockMirror mirror, boolean locked) {
        /** World position of a block of the schematic. */
        public BlockPos toWorld(BlockPos inSchematic) {
            int x = mirror == BlockMirror.FRONT_BACK ? -inSchematic.getX() : inSchematic.getX();
            int z = mirror == BlockMirror.LEFT_RIGHT ? -inSchematic.getZ() : inSchematic.getZ();
            return origin.add(new BlockPos(x, inSchematic.getY(), z).rotate(rotation));
        }
    }

    void closeInterface();
    void signIn();
    String playerName();
    /** The face of the player as a tiny picture, or null while it is not available. */
    PixelImage playerHead();
    /** The face of another player by the id of the account. */
    PixelImage playerHead(String playerId);
    void saveConfig();
    /** Puts text on the clipboard. */
    void copyText(String text);

    SchematicLibrary library();
    /** Lets the player choose schematic files. */
    void pickSchematics(Consumer<List<Path>> chosen);
    /** Shows a folder in the file manager of the computer. */
    void openFolder(Path folder);
    /** Shows how the schematic came to be in the Player Mode. */
    void openTimeLapse(SchematicInfo info);
    /** Places the schematic at the player's position. Reports null when that is not possible. */
    void placeSchematic(SchematicInfo info, Consumer<BlockPos> done);
    boolean isPlaced(SchematicInfo info);
    /** The placement of this schematic in the world, or null. The selected one wins when there are several. */
    Placement placement(SchematicInfo info);
    /** Everything that is loaded and placed in the world. */
    Placements placements();
    /** Shows the new content of a file that was just saved wherever it is placed. */
    void reloadPlacements(SchematicInfo info);

    /** The schematic that is open in viewer, editor and Player Mode. Outlives the interface. */
    Workspace workspace();
    PlayerMode playerMode();
    /** The picture and the settings of the Mapart Studio. Outlives the interface as well. */
    MapartProject mapart();
    /** The plots that are being put together. Outlives the interface as well. */
    PlotPlan plots();
    /** Colours and blocks that are being compared. Outlives the interface as well. */
    PaletteStudio palette();
    /** The block in the hand of the player, or null. */
    Block heldBlock();
    /** The citybuild server of the player, or null when it is unknown. */
    Citybuild citybuild();
    /** What is known about the edge of the plots on every server. */
    PlotScans plotScans();
    /** Looks at the plots around the player. */
    void scanPlots(Citybuild citybuild, Consumer<PlotScans.Outcome> done);
    /** Closes the interface, copies the plot of the player into a schematic and lets them play inside of it. */
    void capturePlot(Citybuild citybuild);
    boolean isCapturingPlot();
    void cancelPlotCapture();
    /** World height of the block below the feet of the player, or null outside of a world. */
    Integer groundHeight();
    /** Lets the player choose a picture. */
    void pickPicture(Consumer<List<Path>> chosen);
    /** Closes the interface and lets the player play inside the opened schematic. Without a place it begins in front of it. */
    void startCreative(BlockPos place);
    /** The same, and others can come in. */
    void startTogether(BlockPos place);
    /** Whether the player is inside the opened schematic, and as what. */
    enum Inside { NO, BUILDER, GUEST }

    Inside inside();
    /** Closes the interface and lets the player choose a place for another schematic in the one in which they are. */
    void paste(SchematicInfo info, SchematicDocument document);
    /** Leaves the opened schematic. The interface stays open. */
    void leaveCreative(Runnable then);
    /** Closes the interface as soon as the schematic of somebody else has arrived. */
    void joinTogether(String code);

    MarketStore market();
    /** Build orders. Outlives the interface, so that files of orders are not loaded again on every visit. */
    OrderStore orders();
    /** What a filled map shows, or null while the server has not sent it. */
    PixelImage mapPicture(ItemStack map);

    List<KeyBinding> keyBindings();
    boolean hasConflict(KeyBinding binding);
    void bind(KeyBinding binding, InputUtil.Key key);
}
