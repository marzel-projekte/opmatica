package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Map;

/**
 * The complete content of a schematic for viewing and editing.
 *
 * @param offset        position of the smallest corner relative to the origin of a placement
 * @param blockEntities contents of chests, signs and similar blocks by position in the grid
 * @param entities      entities whose {@code Pos} is relative to the grid
 */
public record SchematicDocument(BlockGrid grid, BlockPos offset, Map<BlockPos, NbtCompound> blockEntities,
                                List<NbtCompound> entities, String author, String description) {}
