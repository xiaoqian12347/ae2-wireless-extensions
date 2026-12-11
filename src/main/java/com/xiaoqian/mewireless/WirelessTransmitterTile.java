/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.util.EnumSet;
import java.util.UUID;

import javax.annotation.Nullable;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.api.util.DimensionalCoord;
import appeng.core.AEConfig;
import appeng.me.GridAccessException;
import appeng.tile.grid.AENetworkInvTile;
import appeng.tile.inventory.AppEngInternalInventory;
import appeng.util.inv.InvOperation;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandler;

public final class WirelessTransmitterTile extends AENetworkInvTile implements ITickable {

    static final int MIN_RADIUS = 1;
    static final int MAX_CHANNELS = 999;
    static final int DEFAULT_RADIUS = 7;
    static final int DEFAULT_CHANNELS = 32;
    private static final int CHANNEL_EDIT_DELAY = 5;
    private static final DisplayChannels UNKNOWN_CHANNELS = new DisplayChannels(-1, -1, -1);

    static final class DisplayChannels {
        final int capacity;
        final int used;
        final int remaining;

        DisplayChannels(int capacity, int used, int remaining) {
            this.capacity = capacity;
            this.used = used;
            this.remaining = remaining;
        }
    }

    private final TransmitterLinks links = new TransmitterLinks(this);
    private final AppEngInternalInventory inventory = new AppEngInternalInventory(this, 0);
    private int radius = Math.min(DEFAULT_RADIUS, TransmitterConfig.maxRadius());
    private int requestedChannels = DEFAULT_CHANNELS;
    private int appliedRequestedChannels = DEFAULT_CHANNELS;
    private long applyChannelChangeAt = -1;
    private boolean automatic = true;
    private UUID bandId;
    private UUID bandUser;
    private String bandName = "";
    private IGridConnection bandInput;
    private YmBands.Receiver bandReceiver;
    private int bandCapacity;
    private DisplayChannels wiredDisplay = UNKNOWN_CHANNELS;
    private boolean inputOnline;
    private long nextScan;
    private boolean discoveryPending;
    private long nextManualScan;

    public WirelessTransmitterTile() {
        getProxy().setFlags(GridFlags.DENSE_CAPACITY);
        getProxy().setIdlePowerUsage(1.0);
        applyInputSides();
    }

    @Override
    public IItemHandler getInternalInventory() {
        return inventory;
    }

    @Override
    public DimensionalCoord getLocation() {
        return new DimensionalCoord(this);
    }

    @Override
    public void onChangeInventory(IItemHandler inv, int slot, InvOperation operation, ItemStack removed, ItemStack added) {
    }

    int getRadius() {
        return radius;
    }

    int getRequestedChannels() {
        return Math.min(requestedChannels, getInputCapacity());
    }

    int getAppliedChannelLimit() {
        return Math.min(appliedRequestedChannels, getInputCapacity());
    }

    boolean isAutomatic() {
        return automatic;
    }

    TransmitterLinks links() {
        return links;
    }

    void setOwner(EntityPlayer player) {
        getProxy().setOwner(player);
        markDirty();
    }

    boolean canEdit(EntityPlayer player) {
        if (!world.isBlockModifiable(player, pos)) {
            return false;
        }
        if (player.canUseCommand(2, "")) {
            return true;
        }
        try {
            ISecurityGrid security = getProxy().getSecurity();
            if (security.isAvailable()) {
                return security.hasPermission(player, SecurityPermissions.BUILD);
            }
        } catch (GridAccessException ignored) {
        }
        return true;
    }

    void changeRadius(int delta) {
        int value = MathHelper.clamp(radius + delta, MIN_RADIUS, TransmitterConfig.maxRadius());
        if (value != radius) {
            TransmitterDiscovery.unregister(this);
            radius = value;
            TransmitterDiscovery.register(this);
            links.rangeChanged();
            scheduleDiscovery();
            markDirty();
        }
    }

    boolean requestRescan() {
        long time = world.getTotalWorldTime();
        if (time < nextManualScan) {
            return false;
        }
        nextManualScan = time + 10;
        links.retrySavedTargets();
        scheduleDiscovery();
        return true;
    }

    void scheduleDiscovery() {
        discoveryPending = true;
        nextScan = 0;
    }

    void changeRequestedChannels(int delta) {
        int capacity = getInputCapacity();
        if (capacity == 0) {
            return;
        }
        int value = MathHelper.clamp(getRequestedChannels() + delta, 0, Math.min(MAX_CHANNELS, capacity));
        if (value == requestedChannels) {
            return;
        }
        requestedChannels = value;
        applyChannelChangeAt = world.getTotalWorldTime() + CHANNEL_EDIT_DELAY;
        markDirty();
    }

    private void applyChannelChange() {
        int previous = appliedRequestedChannels;
        appliedRequestedChannels = requestedChannels;
        applyChannelChangeAt = -1;
        links.retrySavedTargets();

        if (requestedChannels == 0) {
            links.clearRuntime();
            disconnectBand();
        } else if (appliedRequestedChannels != previous) {
            IGridNode input = getActionableNode();
            IGrid grid = input == null ? null : input.getGrid();
            if (grid != null) {
                grid.<IPathingGrid>getCache(IPathingGrid.class).repath();
            }
        }
        scheduleDiscovery();
    }

    void setAutomatic(boolean automatic) {
        if (this.automatic != automatic) {
            this.automatic = automatic;
            if (!automatic) {
                links.pauseDiscovery();
            } else {
                scheduleDiscovery();
            }
            nextScan = 0;
            markDirty();
        }
    }

    @Nullable
    UUID getBandId() {
        return bandId;
    }

    boolean isWaitingForBand() {
        return bandId != null && bandInput == null;
    }

    String getBandName() {
        return bandName;
    }

    boolean selectBand(EntityPlayer player, @Nullable UUID id) {
        YmBands.Band band = id == null ? null : YmBands.get(world, id);
        if (!canEdit(player) || (id != null && (band == null || !band.permits(player)))) {
            return false;
        }

        applyBandSelection(band, id == null ? null : player.getUniqueID());
        return true;
    }

    private void applyBandSelection(@Nullable YmBands.Band band, @Nullable UUID user) {
        wiredDisplay = UNKNOWN_CHANNELS;
        disconnectBand();
        if (band != null) {
            TransmitterLinks.destroy(getWiredInput());
        }
        links.clearRuntime();
        appliedRequestedChannels = requestedChannels;
        applyChannelChangeAt = -1;
        bandId = band == null ? null : band.id;
        bandCapacity = 0;
        bandUser = user;
        bandName = band == null ? "" : band.name;
        inputOnline = false;
        applyInputSides();
        scheduleDiscovery();
        markDirty();
    }

    private void applyInputSides() {
        getProxy().setValidSides(bandId == null
                ? EnumSet.of(EnumFacing.DOWN) : EnumSet.noneOf(EnumFacing.class));
    }

    @Override
    public void onReady() {
        applyInputSides();
        getProxy().setVisualRepresentation(new ItemStack(getBlockType()));
        super.onReady();
        if (!world.isRemote && links.rangeChanged()) {
            markDirty();
        }
        TransmitterDiscovery.register(this);
        discoveryPending = true;
        nextScan = world.getTotalWorldTime() + Math.floorMod(pos.hashCode(), 20);
    }

    @Override
    @Nullable
    public IGridNode getGridNode(AEPartLocation side) {
        return bandId == null && side == AEPartLocation.DOWN ? super.getGridNode(side) : null;
    }

    @Override
    public AECableType getCableConnectionType(AEPartLocation side) {
        return bandId == null && side == AEPartLocation.DOWN ? AECableType.DENSE_SMART : AECableType.NONE;
    }

    @Override
    public void update() {
        if (!(world instanceof WorldServer) || !getProxy().isReady()) {
            return;
        }
        WorldServer serverWorld = (WorldServer) world;
        long time = world.getTotalWorldTime();
        if (time >= nextScan) {
            nextScan = time + 20;
            updateBandInput();
            boolean online = isInputOnline();
            if (online && !inputOnline) {
                discoveryPending = true;
            }
            inputOnline = online;
            boolean discover = online && automatic && discoveryPending;
            if (discover) {
                discoveryPending = false;
            }
            if (bandId == null || online) {
                links.scan(serverWorld, discover);
            }
        }
        if (applyChannelChangeAt >= 0 && time >= applyChannelChangeAt) {
            applyChannelChange();
        }
        if (links.hasOutput() && !isInputOnline()) {
            links.clearRuntime();
        }
        if (applyChannelChangeAt < 0 && !isWaitingForBand()) {
            links.queueConnections();
        }
    }

    private void updateBandInput() {
        if (bandId == null) {
            return;
        }

        YmBands.Band band = YmBands.get(world, bandId);
        if (band == null && YmBands.isDeleted(world, bandId)) {
            applyBandSelection(null, null);
            return;
        }
        if (band != null && !band.permits(bandUser, world)) {
            band = null;
        }
        if (band != null && !bandName.equals(band.name)) {
            bandName = band.name;
            markDirty();
        }
        IGridNode local = getActionableNode();
        IGridNode sender = band == null ? null : band.sender();
        IGrid senderGrid = sender == null ? null : sender.getGrid();
        if (local == null || senderGrid == null || sender == local) {
            bandCapacity = 0;
            disconnectBand();
            return;
        }
        bandCapacity = AEConfig.instance().getDenseChannelCapacity();
        if (getAppliedChannelLimit() == 0) {
            disconnectBand();
            return;
        }
        if (bandInput != null && TransmitterLinks.isLive(local, bandInput)
                && bandInput.getOtherSide(local) == sender) {
            registerBandReceiver(band);
            return;
        }

        disconnectBand();
        links.clearRuntime();
        if (local.getGrid() != senderGrid) {
            bandInput = TransmitterLinks.connect(local, sender);
            if (bandInput != null) {
                registerBandReceiver(band);
            }
        }
    }

    private void registerBandReceiver(YmBands.Band band) {
        if (bandReceiver != null && bandReceiver.isRegisteredWith(band)) {
            return;
        }
        unregisterBandReceiver();
        bandReceiver = band.registerReceiver(world, pos);
    }

    void unregisterBandReceiver() {
        YmBands.Receiver receiver = bandReceiver;
        bandReceiver = null;
        if (receiver != null) {
            receiver.unregister();
        }
    }

    private void disconnectBand() {
        IGridConnection connection = bandInput;
        bandInput = null;
        TransmitterLinks.destroy(connection);
        unregisterBandReceiver();
    }

    @Nullable
    private IGridConnection getWiredInput() {
        IGridNode node = getActionableNode();
        if (node != null) {
            for (IGridConnection connection : node.getConnections()) {
                if (connection.hasDirection() && connection.getDirection(node) == AEPartLocation.DOWN) {
                    return connection;
                }
            }
        }
        return null;
    }

    @Nullable
    IGridConnection getInputConnection() {
        return bandId == null ? getWiredInput() : bandInput;
    }

    boolean isInputOnline() {
        if (!getProxy().isPowered()) {
            return false;
        }
        if (bandId == null) {
            return getWiredInput() != null;
        }

        IGridNode node = getActionableNode();
        return getAppliedChannelLimit() > 0 && bandInput != null && node != null
                && TransmitterLinks.isLive(node, bandInput);
    }

    int getInputCapacity() {
        if (bandId != null) {
            return bandCapacity;
        }
        if (!getProxy().isPowered()) {
            return 0;
        }
        IGridConnection input = getWiredInput();
        if (input == null) {
            return 0;
        }
        IGridNode wiredNode = input.getOtherSide(getActionableNode());
        return wiredNode.hasFlag(GridFlags.DENSE_CAPACITY)
                ? AEConfig.instance().getDenseChannelCapacity() : AEConfig.instance().getNormalChannelCapacity();
    }

    int getDisplayInputCapacity() {
        int capacity = getInputCapacity();
        if (capacity == 0) {
            return 0;
        }
        return TransmitterCapacity.displayInputCapacity(getActionableNode(), getInputConnection(), capacity, getUsedChannels());
    }

    DisplayChannels getDisplayChannels() {
        int capacity = getDisplayInputCapacity();
        if (capacity < 0) {
            return wiredDisplay;
        }
        int used = getUsedChannels();
        DisplayChannels display = new DisplayChannels(capacity, used,
            Math.max(0, Math.min(getAppliedChannelLimit(), capacity) - used));
        wiredDisplay = display;
        return display;
    }

    int getUsedChannels() {
        return links.getUsedChannels();
    }

    int limitWirelessConnectionCapacity(IGridConnection connection, int capacity) {
        return isWirelessChannelConnection(connection) ? Math.min(capacity, getAppliedChannelLimit()) : capacity;
    }

    public boolean isAtWirelessChannelLimit(IGridConnection connection, int pendingChannels) {
        return isWirelessChannelConnection(connection) && pendingChannels >= getAppliedChannelLimit();
    }

    private boolean isWirelessChannelConnection(IGridConnection connection) {
        return links.isOutputBridge(connection) || connection == bandInput;
    }

    private void clearRuntime() {
        wiredDisplay = UNKNOWN_CHANNELS;
        bandCapacity = 0;
        disconnectBand();
        links.clearRuntime();
        inputOnline = false;
    }

    @Override
    public void onChunkUnload() {
        TransmitterDiscovery.unregister(this);
        clearRuntime();
        super.onChunkUnload();
    }

    @Override
    public void invalidate() {
        TransmitterDiscovery.unregister(this);
        clearRuntime();
        super.invalidate();
    }

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        super.readFromNBT(nbt);
        wiredDisplay = UNKNOWN_CHANNELS;
        int savedRadius = nbt.hasKey("BlockRadius") ? nbt.getInteger("BlockRadius") : DEFAULT_RADIUS;
        radius = MathHelper.clamp(savedRadius, MIN_RADIUS, TransmitterConfig.maxRadius());
        requestedChannels = nbt.hasKey("RequestedChannels")
                ? MathHelper.clamp(nbt.getInteger("RequestedChannels"), 0, MAX_CHANNELS) : DEFAULT_CHANNELS;
        appliedRequestedChannels = requestedChannels;
        applyChannelChangeAt = -1;
        automatic = !nbt.hasKey("Automatic") || nbt.getBoolean("Automatic");
        bandId = nbt.hasUniqueId("Band") ? nbt.getUniqueId("Band") : null;
        bandUser = nbt.hasUniqueId("BandUser") ? nbt.getUniqueId("BandUser") : null;
        bandName = nbt.getString("BandName");
        links.read(nbt);
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        super.writeToNBT(nbt);
        nbt.removeTag("RangeRadius");
        nbt.setInteger("BlockRadius", radius);
        nbt.setInteger("RequestedChannels", requestedChannels);
        nbt.setBoolean("Automatic", automatic);
        if (bandId != null) {
            nbt.setUniqueId("Band", bandId);
            nbt.setString("BandName", bandName);
            if (bandUser != null) {
                nbt.setUniqueId("BandUser", bandUser);
            }
        }
        links.write(nbt);
        return nbt;
    }
}
