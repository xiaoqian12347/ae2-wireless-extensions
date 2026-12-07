/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.io.File;

import net.minecraft.util.math.MathHelper;
import net.minecraftforge.common.config.ConfigCategory;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;

final class TransmitterConfig {

    static final int DEFAULT_MAX_RADIUS = 15;
    static final int RADIUS_LIMIT = 32;

    private static int maxRadius = DEFAULT_MAX_RADIUS;

    private TransmitterConfig() {
    }

    static void load(File file) {
        Configuration config = new Configuration(file);
        maxRadius = readBoundedInt(config, "range", "maxRadius", DEFAULT_MAX_RADIUS, WirelessTransmitterTile.MIN_RADIUS,
                RADIUS_LIMIT, "无线信号发生器允许设置的最大半径。");
        boolean removedLegacyLimits = false;
        if (config.hasCategory("performance")) {
            ConfigCategory performance = config.getCategory("performance");
            removedLegacyLimits = performance.remove("maxEditsPerTick") != null;
            removedLegacyLimits |= performance.remove("maxTargetsPerGridBatch") != null;
        }
        if (removedLegacyLimits || config.hasChanged()) {
            config.save();
        }
    }

    static int maxRadius() {
        return maxRadius;
    }

    private static int readBoundedInt(Configuration config, String category, String key, int fallback, int min, int max, String comment) {
        Property property = config.get(category, key, fallback, comment + " 范围 " + min + " 到 " + max + "。", min, max);
        int configured = property.getInt(fallback);
        int value = MathHelper.clamp(configured, min, max);
        if (!property.isIntValue() || value != configured) {
            property.set(value);
        }
        return value;
    }
}
