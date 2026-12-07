/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */
package com.xiaoqian.mewireless;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.ControllerState;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.core.AEConfig;
import appeng.me.cache.PathGridCache;
import appeng.me.pathfinding.IPathItem;
import appeng.tile.networking.TileController;
import com.xiaoqian.mewireless.mixin.PathGridCacheAccessor;

final class TransmitterCapacity {

    private TransmitterCapacity() {
    }

    static boolean hasController(IGrid grid) {
        return !grid.getMachines(TileController.class).isEmpty();
    }

    static int displayInputCapacity(IGridNode node, IGridConnection segment, int hardwareCapacity, int used) {
        IGrid grid = node == null ? null : node.getGrid();
        if (grid == null) {
            return -1;
        }
        IPathingGrid pathing = grid.getCache(IPathingGrid.class);
        if (!settled(pathing)) {
            return -1;
        }
        if (segment == null || hardwareCapacity == 0) {
            return 0;
        }
        if (pathing.getControllerState() == ControllerState.NO_CONTROLLER) {
            int adHocLimit = Math.min(hardwareCapacity, AEConfig.instance().getNormalChannelCapacity());
            int otherUsed = Math.max(0, ((PathGridCache) pathing).getChannelsInUse() - used);
            return Math.max(0, adHocLimit - otherUsed);
        }
        if (pathing.getControllerState() != ControllerState.CONTROLLER_ONLINE) {
            return 0;
        }
        List<IGridConnection> path = controllerPath(node, segment);
        if (path.isEmpty()) {
            return -1;
        }

        int capacity = hardwareCapacity;
        for (IGridConnection connection : path) {
            int otherUsed = Math.max(0, connection.getUsedChannels() - used);
            capacity = Math.max(0, Math.min(capacity, connectionCapacity(connection) - otherUsed));
        }
        return capacity;
    }

    static boolean settled(IPathingGrid pathing) {
        if (!(pathing instanceof PathGridCacheAccessor)) {
            return false;
        }
        PathGridCacheAccessor cache = (PathGridCacheAccessor) pathing;
        return !cache.ae2WirelessExtensions$isRepathPending() && !cache.ae2WirelessExtensions$isBooting();
    }

    private static List<IGridConnection> controllerPath(IGridNode node, IGridConnection segment) {
        if (segment == null) {
            return Collections.emptyList();
        }
        List<IGridConnection> path = new ArrayList<>();
        Set<IGridNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (visited.add(node)) {
            path.add(segment);
            IGridNode upstream = segment.getOtherSide(node);
            if (upstream.getMachine() instanceof TileController) {
                return path;
            }
            if (!(upstream instanceof IPathItem)) {
                break;
            }
            IPathItem route = ((IPathItem) upstream).getControllerRoute();
            if (!(route instanceof IGridConnection) || route == segment
                    || !TransmitterLinks.isLive(upstream, (IGridConnection) route)) {
                break;
            }
            node = upstream;
            segment = (IGridConnection) route;
        }
        return Collections.emptyList();
    }

    private static int connectionCapacity(IGridConnection connection) {
        int capacity = Math.min(nodeCapacity(connection.a()), nodeCapacity(connection.b()));
        capacity = wirelessConnectionCapacity(connection.a(), connection, capacity);
        return wirelessConnectionCapacity(connection.b(), connection, capacity);
    }

    private static int wirelessConnectionCapacity(IGridNode node, IGridConnection connection, int capacity) {
        return node.getMachine() instanceof WirelessTransmitterTile
                ? ((WirelessTransmitterTile) node.getMachine()).limitWirelessConnectionCapacity(connection, capacity) : capacity;
    }

    private static int nodeCapacity(IGridNode node) {
        return node.hasFlag(GridFlags.DENSE_CAPACITY)
                ? AEConfig.instance().getDenseChannelCapacity() : AEConfig.instance().getNormalChannelCapacity();
    }

    static int targetDemand(IGrid grid) {
        IPathingGrid pathing = grid.getCache(IPathingGrid.class);
        if (!(pathing instanceof PathGridCacheAccessor)) {
            return -1;
        }
        if (settled(pathing) && pathing.getControllerState() == ControllerState.NO_CONTROLLER) {
            int used = ((PathGridCache) pathing).getChannelsInUse();
            if (used > 0) {
                return used;
            }
        }
        return ((PathGridCacheAccessor) pathing).ae2WirelessExtensions$getRequiredNodes().size();
    }

    static ConnectionBudget connectionBudget(WirelessTransmitterTile tile, IGridNode input,
                                             Map<Object, Integer> sharedRemaining) {
        IGrid grid = input == null ? null : input.getGrid();
        if (grid == null) {
            return null;
        }
        IPathingGrid pathing = grid.getCache(IPathingGrid.class);
        if (!settled(pathing)) {
            return null;
        }
        int remaining = Math.max(0, tile.getAppliedChannelLimit() - tile.getUsedChannels());
        if (pathing.getControllerState() == ControllerState.NO_CONTROLLER) {
            int used = ((PathGridCache) pathing).getChannelsInUse();
            int free = used == 0 && targetDemand(grid) != 0 ? 0
                    : Math.max(0, AEConfig.instance().getNormalChannelCapacity() - used);
            sharedRemaining.putIfAbsent(grid, free);
            return new ConnectionBudget(input, grid, true, remaining, Collections.singletonList(grid), sharedRemaining);
        }
        if (pathing.getControllerState() != ControllerState.CONTROLLER_ONLINE) {
            return null;
        }
        List<IGridConnection> path = controllerPath(input, tile.getInputConnection());
        if (path.isEmpty()) {
            return null;
        }
        for (IGridConnection segment : path) {
            sharedRemaining.putIfAbsent(segment, Math.max(0, connectionCapacity(segment) - segment.getUsedChannels()));
        }
        return new ConnectionBudget(input, grid, false, remaining, path, sharedRemaining);
    }

    static final class ConnectionBudget {
        final IGridNode input;
        final IGrid grid;
        final boolean adHoc;
        private final int localRemaining;
        private final List<?> sharedKeys;
        private final Map<Object, Integer> sharedRemaining;

        private ConnectionBudget(IGridNode input, IGrid grid, boolean adHoc, int localRemaining,
                                 List<?> sharedKeys, Map<Object, Integer> sharedRemaining) {
            this.input = input;
            this.grid = grid;
            this.adHoc = adHoc;
            this.localRemaining = localRemaining;
            this.sharedKeys = sharedKeys;
            this.sharedRemaining = sharedRemaining;
        }

        int remaining() {
            int remaining = localRemaining;
            for (Object key : sharedKeys) {
                remaining = Math.min(remaining, sharedRemaining.get(key));
            }
            return remaining;
        }

        void reserve(int channels) {
            for (Object key : sharedKeys) {
                sharedRemaining.put(key, sharedRemaining.get(key) - channels);
            }
        }
    }

    static boolean isLoopedToInput(IGridNode input, IGridNode output, IGridConnection connection, IGridConnection bridge) {
        if (input == null || output == null || connection == null) {
            return false;
        }
        IGridNode start = connection.getOtherSide(output);
        Set<IGridNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<IGridNode> pending = new ArrayDeque<>();
        visited.add(start);
        pending.add(start);
        while (!pending.isEmpty()) {
            IGridNode node = pending.removeFirst();
            if (node == input) {
                return true;
            }
            for (IGridConnection current : node.getConnections()) {
                if (current == bridge || current == connection) {
                    continue;
                }
                IGridNode other = current.getOtherSide(node);
                if (other == input) {
                    return true;
                }
                if (other != output && visited.add(other)) {
                    pending.addLast(other);
                }
            }
        }
        return false;
    }
}
