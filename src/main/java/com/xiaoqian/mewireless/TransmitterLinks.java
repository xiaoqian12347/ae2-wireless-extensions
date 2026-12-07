/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import appeng.api.AEApi;
import appeng.api.exceptions.FailedConnectionException;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.api.parts.IPart;
import appeng.me.helpers.AENetworkProxy;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.Constants;

final class TransmitterLinks {

    private static final int FAILED_RETRY_DELAY = 100;
    private static final int QUEUE_RETRY_DELAY = 10;

    private final WirelessTransmitterTile tile;
    private final Map<TransmitterTarget, Boolean> targets = new LinkedHashMap<>();
    private final Map<TransmitterTarget, IGridConnection> live = new LinkedHashMap<>();
    private final Set<TransmitterTarget> pending = new LinkedHashSet<>();
    private final Map<TransmitterTarget, Long> retryAfter = new LinkedHashMap<>();
    private AENetworkProxy output;
    private IGridConnection outputBridge;
    private long linkRevision;
    private IGrid capacityWaitGrid;
    private long capacityWaitRevision;

    TransmitterLinks(WirelessTransmitterTile tile) {
        this.tile = tile;
    }

    Set<TransmitterTarget> getConnectedTargets() {
        return live.keySet();
    }

    long getLinkRevision() {
        return linkRevision;
    }

    boolean hasTarget(TransmitterTarget target) {
        return targets.containsKey(target);
    }

    void retrySavedTargets() {
        retryAfter.clear();
        capacityWaitGrid = null;
    }

    boolean isManual(TransmitterTarget target) {
        return Boolean.TRUE.equals(targets.get(target));
    }

    boolean toggle(TransmitterTarget target) {
        if (targets.containsKey(target)) {
            disconnect(target);
            return true;
        }
        if (!inRange(target.pos) || !tile.getWorld().isBlockLoaded(target.pos)) {
            return false;
        }
        TileEntity device = tile.getWorld().getTileEntity(target.pos);
        if (!target.exists(device)) {
            return false;
        }
        IGridNode node = target.node(device);
        IGridNode input = tile.getActionableNode();
        IGrid targetGrid = node == null ? null : node.getGrid();
        if (targetGrid != null && ((input != null && input.getGrid() == targetGrid)
                || TransmitterCapacity.hasController(targetGrid))) {
            return false;
        }
        targets.put(target, true);
        pending.add(target);
        tile.markDirty();
        return true;
    }

    void disconnect(TransmitterTarget target) {
        pending.remove(target);
        retryAfter.remove(target);
        if (targets.remove(target) != null) {
            IGridConnection connection = live.remove(target);
            if (connection != null) {
                linkRevision++;
                destroy(connection);
            }
            tile.markDirty();
        }
    }

    boolean rangeChanged() {
        int size = targets.size();
        for (TransmitterTarget target : new ArrayList<>(targets.keySet())) {
            if (!inRange(target.pos)) {
                disconnect(target);
            }
        }
        pending.removeIf(target -> !inRange(target.pos));
        return targets.size() != size;
    }

    void pauseDiscovery() {
        pending.retainAll(targets.keySet());
    }

    void queueNewTarget(TransmitterTarget target) {
        if (!live.containsKey(target)) {
            retryAfter.remove(target);
            pending.add(target);
        }
    }

    void scan(WorldServer world, boolean discover) {
        IGridNode input = tile.getActionableNode();
        if (outputBridge != null && (input == null || !isLive(input, outputBridge))) {
            clearRuntime();
        }
        IGridNode source = output == null ? null : output.getNode();
        long now = world.getTotalWorldTime();
        for (Iterator<Map.Entry<TransmitterTarget, IGridConnection>> it = live.entrySet().iterator(); it.hasNext();) {
            Map.Entry<TransmitterTarget, IGridConnection> entry = it.next();
            TransmitterTarget target = entry.getKey();
            IGridConnection connection = entry.getValue();
            if (!world.isBlockLoaded(target.pos) || source == null || !isLive(source, connection)
                    || target.node(world.getTileEntity(target.pos)) != connection.getOtherSide(source)
                    || TransmitterCapacity.isLoopedToInput(input, source, connection, outputBridge)) {
                it.remove();
                linkRevision++;
                destroy(connection);
                retryLater(target, now);
            }
        }
        boolean removed = false;
        for (Iterator<TransmitterTarget> it = targets.keySet().iterator(); it.hasNext();) {
            TransmitterTarget target = it.next();
            if (live.containsKey(target) || pending.contains(target)
                    || now < retryAfter.getOrDefault(target, 0L) || !world.isBlockLoaded(target.pos)) {
                continue;
            }
            if (!target.exists(world.getTileEntity(target.pos))) {
                it.remove();
                retryAfter.remove(target);
                removed = true;
            } else {
                pending.add(target);
            }
        }
        if (removed) {
            tile.markDirty();
        }
        if (!discover) {
            return;
        }

        List<TransmitterTarget> candidates = new ArrayList<>();
        BlockPos origin = tile.getPos();
        int radius = tile.getRadius();
        for (int x = (origin.getX() - radius) >> 4; x <= (origin.getX() + radius) >> 4; x++) {
            for (int z = (origin.getZ() - radius) >> 4; z <= (origin.getZ() + radius) >> 4; z++) {
                Chunk chunk = world.getChunkProvider().getLoadedChunk(x, z);
                if (chunk == null) {
                    continue;
                }
                for (TileEntity device : chunk.getTileEntityMap().values()) {
                    if (inRange(device.getPos())) {
                        TransmitterTarget.forEachCandidate(device, (target, manualOnly) -> {
                            if (!manualOnly && !targets.containsKey(target)) {
                                candidates.add(target);
                            }
                        });
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(target -> origin.distanceSq(target.pos)));
        candidates.forEach(this::queueNewTarget);
    }

    boolean isOutputBridge(IGridConnection connection) {
        return connection == outputBridge;
    }

    boolean hasOutput() {
        return outputBridge != null;
    }

    int getUsedChannels() {
        return outputBridge == null ? 0 : outputBridge.getUsedChannels();
    }

    int getUsedChannels(TransmitterTarget target) {
        IGridConnection connection = live.get(target);
        return connection == null ? 0 : connection.getUsedChannels();
    }

    private boolean ensureOutput(IGridNode input) {
        if (outputBridge != null) {
            return isLive(input, outputBridge);
        }
        AENetworkProxy proxy = new AENetworkProxy(tile, "WirelessOutput", ItemStack.EMPTY, false);
        proxy.setIdlePowerUsage(0);
        proxy.setFlags(GridFlags.DENSE_CAPACITY);
        proxy.onReady();
        IGridNode node = proxy.getNode();
        if (node != null) {
            node.setPlayerID(input.getPlayerID());
            IGridConnection bridge = connect(input, node);
            if (bridge != null) {
                output = proxy;
                outputBridge = bridge;
                return true;
            }
        }
        proxy.invalidate();
        return false;
    }

    WirelessTransmitterTile transmitter() {
        return tile;
    }

    void queueConnections() {
        if (canSubmit()) {
            TransmitterConnections.request(this);
        }
    }

    private boolean canSubmit() {
        if (pending.isEmpty() || tile.isInvalid() || !tile.isInputOnline() || tile.getAppliedChannelLimit() <= 0) {
            return false;
        }
        if (capacityWaitGrid != null) {
            IGridNode input = tile.getActionableNode();
            IGrid grid = input == null ? null : input.getGrid();
            if (grid == capacityWaitGrid
                    && grid.<TransmitterGridCache>getCache(TransmitterGridCache.class).getRoutingRevision() == capacityWaitRevision) {
                return false;
            }
            capacityWaitGrid = null;
        }
        return true;
    }

    TransmitterCapacity.ConnectionBudget prepareBudget(Map<Object, Integer> sharedRemaining) {
        if (!canSubmit()) {
            return null;
        }
        IGridNode input = tile.getActionableNode();
        TransmitterCapacity.ConnectionBudget budget = TransmitterCapacity.connectionBudget(tile, input, sharedRemaining);
        if (budget != null && budget.remaining() == 0) {
            waitForCapacity(budget.grid);
            return null;
        }
        return budget;
    }

    private void waitForCapacity(IGrid grid) {
        capacityWaitGrid = grid;
        capacityWaitRevision = grid.<TransmitterGridCache>getCache(TransmitterGridCache.class).getRoutingRevision();
    }

    void connectReady(TransmitterCapacity.ConnectionBudget budget) {
        if (!canSubmit()) {
            return;
        }
        IGridNode input = tile.getActionableNode();
        if (input != budget.input || input.getGrid() != budget.grid
                || (budget.adHoc && !TransmitterCapacity.settled(budget.grid.getCache(IPathingGrid.class)))) {
            return;
        }
        int available = budget.remaining();
        int remaining = available;
        if (remaining == 0) {
            waitForCapacity(budget.grid);
            return;
        }
//        long now = tile.getWorld().getTotalWorldTime();
//        for (Iterator<TransmitterTarget> it = pending.iterator(); it.hasNext() && remaining > 0;) {
//            TransmitterTarget target = it.next();
//        按照距离连接
        long now = tile.getWorld().getTotalWorldTime();
        BlockPos origin = tile.getPos();
        List<TransmitterTarget> ordered = new ArrayList<>(pending);
        ordered.sort(Comparator.comparingDouble(target -> origin.distanceSq(target.pos)));
        for (TransmitterTarget target : ordered) {
            if (remaining <= 0) {
                break;
            }
            if (!pending.contains(target)) {
                continue;
            }
            if (!inRange(target.pos)) {
                pending.remove(target);
                retryAfter.remove(target);
                continue;
            }
            if (now < retryAfter.getOrDefault(target, 0L)) {
                continue;
            }
            if (!tile.getWorld().isBlockLoaded(target.pos)) {
                retryAfter.put(target, now + QUEUE_RETRY_DELAY);
                continue;
            }

            TileEntity device = tile.getWorld().getTileEntity(target.pos);
            if (!target.exists(device)) {
                pending.remove(target);
                retryAfter.remove(target);
                if (targets.remove(target) != null) {
                    tile.markDirty();
                }
                continue;
            }
            IPart part = target.part(device);
            if ((TransmitterTarget.requiresManualBinding(part) && !isManual(target))
                    || (target.isPart() && TransmitterTarget.hasCenter(device) && !hasTarget(target))) {
                pending.remove(target);
                continue;
            }

            IGridNode node = target.node(device);
            IGrid targetGrid = node == null ? null : node.getGrid();
            if (targetGrid == null) {
                retryAfter.put(target, now + QUEUE_RETRY_DELAY);
                continue;
            }
            if (targetGrid == input.getGrid() || TransmitterCapacity.hasController(targetGrid)) {
                pending.remove(target);
                retryLater(target, now);
                continue;
            }
            int demand = TransmitterCapacity.targetDemand(targetGrid);
            if (budget.adHoc && (demand < 0 || demand > remaining)) {
                retryAfter.put(target, now + QUEUE_RETRY_DELAY);
                continue;
            }
            if (!ensureOutput(input)) {
                retryAfter.put(target, now + QUEUE_RETRY_DELAY);
                continue;
            }

            IGridNode source = output.getNode();
            IGrid latestSource = source == null ? null : source.getGrid();
            IGrid latestTarget = node.getGrid();
            if (latestSource == null || latestTarget == null || latestTarget != targetGrid) {
                retryAfter.put(target, now + QUEUE_RETRY_DELAY);
                continue;
            }
            if (latestTarget == latestSource || TransmitterCapacity.hasController(latestTarget)) {
                pending.remove(target);
                retryLater(target, now);
                continue;
            }

            pending.remove(target);
            IGridConnection connection = connect(source, node);
            if (connection == null) {
                retryLater(target, now);
                continue;
            }
            remaining -= demand < 0 ? remaining : Math.min(demand, remaining);
            live.put(target, connection);
            linkRevision++;
            retryAfter.remove(target);
            if (targets.putIfAbsent(target, false) == null) {
                tile.markDirty();
            }
        }
        budget.reserve(available - remaining);
        if (remaining == 0 && !pending.isEmpty()) {
            waitForCapacity(input.getGrid());
        }
    }

    private void retryLater(TransmitterTarget target, long now) {
        if (targets.containsKey(target)) {
            retryAfter.put(target, now + FAILED_RETRY_DELAY);
        }
    }

    boolean inRange(BlockPos pos) {
        BlockPos origin = tile.getPos();
        int radius = tile.getRadius();
        return !pos.equals(origin)
                && Math.abs(pos.getX() - origin.getX()) <= radius
                && Math.abs(pos.getY() - origin.getY()) <= radius
                && Math.abs(pos.getZ() - origin.getZ()) <= radius;
    }

    static boolean isLive(IGridNode node, IGridConnection connection) {
        for (IGridConnection current : node.getConnections()) {
            if (current == connection) {
                return true;
            }
        }
        return false;
    }

    static IGridConnection connect(IGridNode source, IGridNode target) {
        boolean alreadyChanging = TransmitterGridCache.beginWirelessChange();
        try {
            return AEApi.instance().grid().createGridConnection(source, target);
        } catch (FailedConnectionException e) {
            return null;
        } finally {
            TransmitterGridCache.endWirelessChange(alreadyChanging);
        }
    }

    static void destroy(IGridConnection connection) {
        if (connection != null && isLive(connection.a(), connection)) {
            boolean alreadyChanging = TransmitterGridCache.beginWirelessChange();
            try {
                connection.destroy();
            } finally {
                TransmitterGridCache.endWirelessChange(alreadyChanging);
            }
        }
    }

    void clearRuntime() {
        destroy(outputBridge);
        outputBridge = null;
        live.values().forEach(TransmitterLinks::destroy);
        if (output != null) {
            boolean alreadyChanging = TransmitterGridCache.beginWirelessChange();
            try {
                output.invalidate();
            } finally {
                TransmitterGridCache.endWirelessChange(alreadyChanging);
            }
            output = null;
        }
        if (!live.isEmpty()) {
            live.clear();
            linkRevision++;
        }
        retrySavedTargets();
        pending.clear();
    }

    void read(NBTTagCompound nbt) {
        targets.clear();
        NBTTagList saved = nbt.getTagList("Targets", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < saved.tagCount(); i++) {
            NBTTagCompound entry = saved.getCompoundTagAt(i);
            TransmitterTarget target = TransmitterTarget.read(entry, "Pos");
            if (target != null) {
                targets.put(target, entry.getBoolean("Manual"));
            }
        }
    }

    void write(NBTTagCompound nbt) {
        NBTTagList saved = new NBTTagList();
        targets.forEach((target, manual) -> {
            NBTTagCompound entry = new NBTTagCompound();
            target.write(entry, "Pos");
            entry.setBoolean("Manual", manual);
            saved.appendTag(entry);
        });
        nbt.setTag("Targets", saved);
        nbt.removeTag("IgnoredTargets");
    }
}
