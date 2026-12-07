/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless.mixin;

import appeng.api.parts.IPart;
import appeng.api.util.AEPartLocation;
import appeng.parts.CableBusContainer;
import com.xiaoqian.mewireless.TransmitterDiscovery;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CableBusContainer.class, remap = false)
abstract class CableBusContainerMixin {

    @Shadow
    public abstract TileEntity getTile();

    @Shadow
    public abstract IPart getPart(AEPartLocation side);

    @Shadow
    public abstract boolean isInWorld();

    @Inject(method = "removeFromWorld", at = @At("HEAD"))
    private void meWireless$beforeHostRemoved(CallbackInfo callback) {
        TileEntity tile = getTile();
        if (isInWorld() && tile.isInvalid()) {
            TransmitterDiscovery.partHostRemoved(tile);
        }
    }

    @Inject(method = "removePart", at = @At("HEAD"))
    private void meWireless$beforePartRemoved(AEPartLocation side, boolean suppressUpdate, CallbackInfo callback) {
        if (side != AEPartLocation.INTERNAL && getPart(side) != null) {
            TransmitterDiscovery.partRemoved(getTile(), side);
        }
    }

    @Inject(method = "removePart", at = @At("RETURN"))
    private void meWireless$afterCableRemoved(AEPartLocation side, boolean suppressUpdate, CallbackInfo callback) {
        if (side == AEPartLocation.INTERNAL && !suppressUpdate) {
            TransmitterDiscovery.partRemoved(getTile(), side);
        }
    }
}
