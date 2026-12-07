/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.util.function.BiConsumer;

import javax.annotation.Nullable;

import appeng.api.implementations.parts.IPartCable;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.parts.PartItemStack;
import appeng.api.util.AEPartLocation;
import appeng.parts.p2p.PartP2PTunnel;
import appeng.tile.networking.TileController;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;

final class TransmitterTarget {

    final BlockPos pos;
    final AEPartLocation side;
    private final boolean cable;

    TransmitterTarget(BlockPos pos, AEPartLocation side) {
        this(pos, side, false);
    }

    private TransmitterTarget(BlockPos pos, AEPartLocation side, boolean cable) {
        this.pos = pos.toImmutable();
        this.side = side;
        this.cable = cable;
    }

    static TransmitterTarget block(BlockPos pos) {
        return new TransmitterTarget(pos, AEPartLocation.INTERNAL);
    }

    static TransmitterTarget cable(BlockPos pos) {
        return new TransmitterTarget(pos, AEPartLocation.INTERNAL, true);
    }

    boolean isCable() {
        return cable;
    }

    boolean isPart() {
        return side != AEPartLocation.INTERNAL;
    }

    @Nullable
    IPart part(@Nullable TileEntity tile) {
        if (tile == null || tile.isInvalid() || !isPart() || !(tile instanceof IPartHost)) {
            return null;
        }
        IPart part = ((IPartHost) tile).getPart(side);
        return part instanceof IPartCable ? null : part;
    }

    boolean exists(@Nullable TileEntity tile) {
        if (cable) {
            return centerPart(tile) instanceof IPartCable;
        }
        return isPart() ? part(tile) != null : isBlockCandidate(tile);
    }

    ItemStack getItemStack(World world) {
        if (!world.isBlockLoaded(pos)) {
            return ItemStack.EMPTY;
        }
        TileEntity tile = world.getTileEntity(pos);
        if (!exists(tile)) {
            return ItemStack.EMPTY;
        }
        ItemStack stack;
        if (isCable() || isPart()) {
            IPart part = isCable() ? centerPart(tile) : part(tile);
            stack = part == null ? ItemStack.EMPTY : part.getItemStack(PartItemStack.NETWORK);
        } else {
            IGridNode node = node(tile);
            stack = node == null ? ItemStack.EMPTY : node.getGridBlock().getMachineRepresentation();
            if (stack == null || stack.isEmpty()) {
                IBlockState state = world.getBlockState(pos);
                stack = state.getBlock().getItem(world, pos, state);
            }
        }
        return stack == null ? ItemStack.EMPTY : stack;
    }

    @Nullable
    IGridNode node(@Nullable TileEntity tile) {
        if (cable) {
            return centerCableNode(tile);
        }
        if (isPart()) {
            IPart part = part(tile);
            return part == null ? null : part.getGridNode();
        }
        if (isBlockCandidate(tile)) {
            IGridHost host = (IGridHost) tile;
            for (AEPartLocation face : AEPartLocation.SIDE_LOCATIONS) {
                IGridNode node = host.getGridNode(face);
                if (node != null) {
                    return node;
                }
            }
        }
        return null;
    }

    static boolean hasCenter(@Nullable TileEntity tile) {
        return centerPart(tile) != null;
    }

    @Nullable
    static IGridNode centerCableNode(@Nullable TileEntity tile) {
        IPart center = centerPart(tile);
        return center instanceof IPartCable ? center.getGridNode() : null;
    }

    @Nullable
    private static IPart centerPart(@Nullable TileEntity tile) {
        return tile instanceof IPartHost && !tile.isInvalid() ? ((IPartHost) tile).getPart(AEPartLocation.INTERNAL) : null;
    }

    static boolean isBlockCandidate(@Nullable TileEntity tile) {
        return tile != null && !tile.isInvalid() && tile instanceof IGridHost && !(tile instanceof IPartHost)
                && !(tile instanceof WirelessTransmitterTile) && !(tile instanceof TileController)
                && !tile.getClass().getName().equals("com.xinyihl.ymadditions.common.title.TileNetworkHub");
    }

    static void forEachCandidate(TileEntity tile, BiConsumer<TransmitterTarget, Boolean> action) {
        if (isBlockCandidate(tile)) {
            action.accept(block(tile.getPos()), false);
        } else if (tile instanceof IPartHost && !tile.isInvalid()) {
            IPart center = centerPart(tile);
            if (center != null) {
                if (center instanceof IPartCable) {
                    action.accept(cable(tile.getPos()), false);
                }
                return;
            }
            IPartHost host = (IPartHost) tile;
            for (AEPartLocation face : AEPartLocation.SIDE_LOCATIONS) {
                IPart part = host.getPart(face);
                IGridNode node = part == null || part instanceof IPartCable ? null : part.getGridNode();
                if (node != null && !node.getGridBlock().isWorldAccessible()) {
                    action.accept(new TransmitterTarget(tile.getPos(), face), requiresManualBinding(part));
                }
            }
        }
    }

    static boolean requiresManualBinding(@Nullable IPart part) {
        return part instanceof PartP2PTunnel || (part != null && part.getExternalFacingNode() != null);
    }

    @Nullable
    static TransmitterTarget read(NBTTagCompound entry, String positionKey) {
        if (!entry.hasKey(positionKey, Constants.NBT.TAG_LONG)) {
            return null;
        }
        BlockPos pos = BlockPos.fromLong(entry.getLong(positionKey));
        if (!entry.hasKey("Side")) {
            return entry.getBoolean("Cable") ? cable(pos) : block(pos);
        }
        int side = entry.getInteger("Side");
        return entry.hasKey("Side", Constants.NBT.TAG_INT) && side >= 0 && side < AEPartLocation.SIDE_LOCATIONS.length
                ? new TransmitterTarget(pos, AEPartLocation.fromOrdinal(side)) : null;
    }

    void write(NBTTagCompound entry, String positionKey) {
        entry.setLong(positionKey, pos.toLong());
        if (isPart()) {
            entry.setInteger("Side", side.ordinal());
        } else if (cable) {
            entry.setBoolean("Cable", true);
        }
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof TransmitterTarget)) {
            return false;
        }
        TransmitterTarget target = (TransmitterTarget) other;
        return cable == target.cable && side == target.side && pos.equals(target.pos);
    }

    @Override
    public int hashCode() {
        return 31 * pos.hashCode() + (cable ? AEPartLocation.INTERNAL.ordinal() + 1 : side.ordinal());
    }
}
