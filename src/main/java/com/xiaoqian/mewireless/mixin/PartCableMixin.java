/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless.mixin;

import java.util.EnumSet;

import appeng.api.util.AEPartLocation;
import appeng.parts.networking.PartCable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = PartCable.class, remap = false)
abstract class PartCableMixin {

    @ModifyVariable(method = "setConnections", at = @At("HEAD"), argsOnly = true)
    private EnumSet<AEPartLocation> meWireless$physicalSides(EnumSet<AEPartLocation> sides) {
        if (!sides.contains(AEPartLocation.INTERNAL)) {
            return sides;
        }
        EnumSet<AEPartLocation> physical = sides.clone();
        physical.remove(AEPartLocation.INTERNAL);
        return physical;
    }
}
