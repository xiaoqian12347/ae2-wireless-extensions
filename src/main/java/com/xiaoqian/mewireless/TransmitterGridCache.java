/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridCache;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridStorage;
import appeng.api.networking.events.MENetworkBootingStatusChange;
import appeng.api.networking.events.MENetworkControllerChange;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.parts.IPart;
import net.minecraft.tileentity.TileEntity;

public final class TransmitterGridCache implements IGridCache {

    private static final ThreadLocal<Boolean> WIRELESS_CHANGE = new ThreadLocal<>();

    private final IGrid grid;
    private int recheckIn;
    private long routingRevision;

    public TransmitterGridCache(IGrid grid) {
        this.grid = grid;
    }

    long getRoutingRevision() {
        return routingRevision;
    }

    @MENetworkEventSubscribe
    public void onBootStatusChange(MENetworkBootingStatusChange event) {
        routingRevision++;
    }

    static boolean beginWirelessChange() {
        boolean alreadyChanging = Boolean.TRUE.equals(WIRELESS_CHANGE.get());
        WIRELESS_CHANGE.set(true);
        return alreadyChanging;
    }

    static void endWirelessChange(boolean alreadyChanging) {
        if (!alreadyChanging) {
            WIRELESS_CHANGE.remove();
        }
    }

    private void scheduleRecheck() {
        if (!Boolean.TRUE.equals(WIRELESS_CHANGE.get())) {
            recheckIn = 2;
        }
    }

    @Override
    public void addNode(IGridNode node, IGridHost machine) {
        scheduleRecheck();
    }

    @Override
    public void removeNode(IGridNode node, IGridHost machine) {
        scheduleRecheck();
    }

    @Override
    public void onSplit(IGridStorage storage) {
        scheduleRecheck();
    }

    @Override
    public void onJoin(IGridStorage storage) {
        scheduleRecheck();
    }

    @Override
    public void populateGridStorage(IGridStorage storage) {
    }

    @MENetworkEventSubscribe
    public void onControllerChange(MENetworkControllerChange event) {
        scheduleRecheck();
    }

    @Override
    public void onUpdateTick() {
        if (recheckIn == 0 || --recheckIn != 0 || grid.isEmpty()) {
            return;
        }

        for (IGridNode node : grid.getNodes()) {
            if (node.isActive()) {
                continue;
            }
            IGridHost machine = node.getMachine();
            if (machine instanceof TileEntity && TransmitterTarget.isBlockCandidate((TileEntity) machine)) {
                TileEntity device = (TileEntity) machine;
                TransmitterDiscovery.deviceChanged(device.getWorld(), device.getPos());
            } else if (machine instanceof IPart) {
                TransmitterDiscovery.partNodeChanged(node);
            }
        }
    }
}
