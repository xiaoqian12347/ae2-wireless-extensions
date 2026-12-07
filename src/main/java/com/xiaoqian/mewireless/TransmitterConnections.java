/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.world.WorldServer;

final class TransmitterConnections {

    private static final Set<TransmitterLinks> REQUESTS = new LinkedHashSet<>();

    private TransmitterConnections() {
    }

    static void request(TransmitterLinks links) {
        REQUESTS.add(links);
    }

    static void clear(WorldServer world) {
        REQUESTS.removeIf(links -> links.transmitter().getWorld() == world);
    }

    static void connectQueued() {
        if (REQUESTS.isEmpty()) {
            return;
        }
        List<TransmitterLinks> ready = new ArrayList<>(REQUESTS);
        REQUESTS.clear();
        Map<Object, Integer> sharedRemaining = new IdentityHashMap<>();
        List<TransmitterCapacity.ConnectionBudget> budgets = new ArrayList<>(ready.size());
        for (TransmitterLinks links : ready) {
            budgets.add(links.prepareBudget(sharedRemaining));
        }
        for (int i = 0; i < ready.size(); i++) {
            TransmitterCapacity.ConnectionBudget budget = budgets.get(i);
            if (budget != null) {
                ready.get(i).connectReady(budget);
            }
        }
    }
}
