/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless.mixin;

import java.util.Set;

import appeng.api.networking.IGridNode;
import appeng.me.cache.PathGridCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = PathGridCache.class, remap = false)
public interface PathGridCacheAccessor {

    @Accessor("updateNetwork")
    boolean ae2WirelessExtensions$isRepathPending();

    @Accessor("booting")
    boolean ae2WirelessExtensions$isBooting();

    @Accessor("requireChannels")
    Set<IGridNode> ae2WirelessExtensions$getRequiredNodes();
}
