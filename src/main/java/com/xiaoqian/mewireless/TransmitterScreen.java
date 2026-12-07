/*
 * Copyright (c) 2026 xiaoqian
 * SPDX-License-Identifier: LGPL-3.0-only
 */

package com.xiaoqian.mewireless;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

import com.xiaoqian.mewireless.TransmitterContainer.Setting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

@SideOnly(Side.CLIENT)
final class TransmitterScreen extends GuiContainer {

    private static final ResourceLocation BACKGROUND =
            new ResourceLocation(MEWireless.MOD_ID, "textures/gui/wireless_signal_generator.png");
    private static final String KEY = "gui.ae2_wireless_extensions.transmitter.";
    private static final int TEXT = 0x36374A;
    private static final int PANEL_COLOR = 0xFFC9CAD3;
    private static final int SECONDARY = 0x51536B;
    private static final int ACCENT = 0x564583;
    private static final int ROW_HOVER = 0xFFCECFDF;
    private static final int ROW_SELECTED = 0xFFE7E0F1;
    private static final int UI_WIDTH = 176;
    private static final int UI_HEIGHT = 222;
    private static final int SETTING_COUNT = Setting.values().length;
    private static final int OPEN_BANDS = 100;
    private static final int CLEAR_BAND = OPEN_BANDS + 1;
    private static final int OPEN_CONNECTIONS = OPEN_BANDS + 2;
    private static final int BACK = OPEN_BANDS + 3;
    private static final int PREVIOUS = OPEN_BANDS + 4;
    private static final int NEXT = OPEN_BANDS + 5;
    private static final int FIRST_ROW = OPEN_BANDS + 6;
    private static final int OVERLAY = FIRST_ROW + TransmitterPackets.ROWS;
    private static final int RESCAN = OVERLAY + 1;
    private static final int ROW_TOP = 43;
    private static final int ROW_HEIGHT = 14;
    private static final int ROW_STEP = 15;
    private static final int ROW_LEFT = 9;
    private static final int ROW_TEXT_X = 12;
    private static final int CONNECTION_ROW_RIGHT = 123;
    private static final int BAND_ROW_RIGHT = 167;
    private static final int UNLINK_X = 124;
    private static final int UNLINK_WIDTH = 42;

    private enum Page { MAIN, BANDS, CONNECTIONS }

    private final TransmitterContainer menu;
    private final BlockPos origin;
    private PanelButton overlay;
    private boolean overlayPressed;
    private TransmitterTarget lastCoordinate;
    private long lastCoordinateClick;
    private int requestedPage = -1;
    private final Map<Setting, PanelButton> settings = new EnumMap<>(Setting.class);
    private Page page = Page.MAIN;
    private Page pendingPage;
    private PanelButton clearBand;
    private PanelButton rescan;
    private PanelButton connections;
    private PanelButton previous;
    private PanelButton next;
    private final PanelButton[] rows = new PanelButton[TransmitterPackets.ROWS];

    TransmitterScreen(TransmitterContainer menu, BlockPos origin) {
        super(menu);
        this.menu = menu;
        this.origin = origin;
        xSize = UI_WIDTH;
        ySize = UI_HEIGHT;
    }

    @Override
    public void initGui() {
        super.initGui();
        buttonList.clear();
        settings.clear();
        overlay = addControl(OVERLAY, -19, 22, 18, 18, "");
        if (page != Page.MAIN) {
            previous = addControl(PREVIOUS, 9, 110, 16, 15, "<");
            next = addControl(NEXT, 65, 110, 16, 15, ">");
            addControl(BACK, 113, 110, 51, 15, I18n.format(KEY + "back"));
            if (page == Page.CONNECTIONS) {
                for (int i = 0; i < rows.length; i++) {
                    int y = ROW_TOP + i * ROW_STEP;
                    rows[i] = addControl(FIRST_ROW + i, UNLINK_X, y, UNLINK_WIDTH, ROW_HEIGHT,
                            I18n.format(KEY + "disconnect"));
                }
            }
            return;
        }

        addControl(OPEN_BANDS, 135, 23, 13, 13, "\u25BC");
        clearBand = addControl(CLEAR_BAND, 154, 22, 15, 16, "\u00D7");
        addSetting(Setting.CHANNELS_MINUS_TEN, 50, 75, 22, 15, "-10");
        addSetting(Setting.CHANNELS_MINUS_ONE, 74, 75, 18, 15, "-1");
        addSetting(Setting.CHANNELS_PLUS_ONE, 121, 75, 20, 15, "+1");
        addSetting(Setting.CHANNELS_PLUS_TEN, 143, 75, 26, 15, "+10");
        addSetting(Setting.RANGE_MINUS, 46, 97, 13, 14, "-");
        addSetting(Setting.RANGE_PLUS, 86, 97, 13, 14, "+");
        addSetting(Setting.AUTOMATIC, 107, 99, 28, 12, I18n.format(KEY + "automatic"));
        addSetting(Setting.MANUAL, 135, 99, 32, 12, I18n.format(KEY + "manual"));
        rescan = addControl(RESCAN, 106, 115, 30, 13, I18n.format(KEY + "rescan_short"));
        connections = addControl(OPEN_CONNECTIONS, 138, 115, 31, 13, I18n.format(KEY + "connections_short"));
    }

    private void addSetting(Setting setting, int x, int y, int width, int height, String label) {
        settings.put(setting, addControl(setting.ordinal(), x, y, width, height, label));
    }

    private PanelButton addControl(int id, int x, int y, int width, int height, String label) {
        PanelButton button = new PanelButton(id, guiLeft + x, guiTop + y, width, height, label);
        buttonList.add(button);
        return button;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (page == Page.MAIN) {
            int channels = menu.getRequestedChannels();
            NBTTagCompound data = menu.getSnapshot();
            boolean editable = data.getBoolean("Editable");
            boolean band = data.hasUniqueId("Band");
            clearBand.enabled = editable && band;
            rescan.enabled = editable;
            boolean canSubtract = editable && channels > 0;
            boolean canAdd = editable && channels < Math.min(data.getInteger("InputCapacity"), WirelessTransmitterTile.MAX_CHANNELS);
            settings.get(Setting.CHANNELS_MINUS_TEN).enabled = canSubtract;
            settings.get(Setting.CHANNELS_MINUS_ONE).enabled = canSubtract;
            settings.get(Setting.CHANNELS_PLUS_ONE).enabled = canAdd;
            settings.get(Setting.CHANNELS_PLUS_TEN).enabled = canAdd;
            settings.get(Setting.RANGE_MINUS).enabled = editable && menu.getRadius() > WirelessTransmitterTile.MIN_RADIUS;
            settings.get(Setting.RANGE_PLUS).enabled = editable && menu.getRadius() < menu.getMaxRadius();
            settings.get(Setting.AUTOMATIC).enabled = editable;
            settings.get(Setting.MANUAL).enabled = editable;
            settings.get(Setting.AUTOMATIC).selected = menu.isAutomatic();
            settings.get(Setting.MANUAL).selected = !menu.isAutomatic();
        } else {
            NBTTagCompound data = menu.getSnapshot();
            boolean matching = data.getInteger("Kind") == page.ordinal();
            NBTTagList entries = getRows();
            previous.enabled = matching && data.getInteger("Page") > 0;
            next.enabled = matching && data.getInteger("Page") + 1 < data.getInteger("Pages");
            if (page == Page.CONNECTIONS) {
                for (int i = 0; i < rows.length; i++) {
                    PanelButton button = rows[i];
                    button.visible = i < entries.tagCount()
                            && TransmitterTarget.read(entries.getCompoundTagAt(i), "Target") != null;
                    button.enabled = data.getBoolean("Editable");
                }
            }
        }

        overlay.selected = TransmitterOverlay.isEnabled(origin);
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        renderHoveredToolTip(mouseX, mouseY);
        drawOverlayIcon();
        if (overlay.mousePressed(mc, mouseX, mouseY)) {
            drawHoveringText(I18n.format(KEY + (overlay.selected ? "hide_overlay" : "show_overlay")),
                    mouseX, mouseY);
        } else if (page == Page.MAIN) {
            drawMainTooltips(mouseX, mouseY);
        } else if (page == Page.CONNECTIONS) {
            drawConnectionTooltip(mouseX, mouseY);
        }
    }

    private void drawMainTooltips(int mouseX, int mouseY) {
        if (rescan.isMouseOver()) {
            drawHoveringText(I18n.format(KEY + (menu.isAutomatic() ? "rescan" : "retry")), mouseX, mouseY);
        } else if (connections.isMouseOver()) {
            drawHoveringText(I18n.format(KEY + "connections"), mouseX, mouseY);
        }
    }

    private void drawConnectionTooltip(int mouseX, int mouseY) {
        NBTTagList entries = getRows();
        int index = connectionRowAt(mouseX - guiLeft, mouseY - guiTop, entries);
        if (index < 0) {
            return;
        }
        NBTTagCompound entry = entries.getCompoundTagAt(index);
        TransmitterTarget target = TransmitterTarget.read(entry, "Target");
        if (target == null) {
            return;
        }

        int padding = 4;
        int margin = 2;
        int maxTextWidth = Math.max(0, width - 2 * (padding + margin));
        String first = fontRenderer.trimStringToWidth(I18n.format(KEY + "coordinates", coordinates(target.pos)), maxTextWidth);
        String second = fontRenderer.trimStringToWidth(I18n.format(KEY + "connection_channels", entry.getInteger("Used")), maxTextWidth);
        int tooltipWidth = Math.max(fontRenderer.getStringWidth(first), fontRenderer.getStringWidth(second)) + padding * 2;
        int lineStep = fontRenderer.FONT_HEIGHT + 3;
        int tooltipHeight = lineStep + fontRenderer.FONT_HEIGHT + padding * 2;
        int x = mouseX + 10;
        if (x + tooltipWidth > width - margin) {
            x = mouseX - tooltipWidth - 10;
        }
        x = Math.max(margin, Math.min(x, width - margin - tooltipWidth));
        int y = mouseY + 8;
        if (y + tooltipHeight > height - margin) {
            y = mouseY - tooltipHeight - 8;
        }
        y = Math.max(margin, Math.min(y, height - margin - tooltipHeight));

        GlStateManager.disableLighting();
        GlStateManager.disableDepth();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        drawRect(x, y, x + tooltipWidth, y + tooltipHeight, 0xFF100010);
        int border = 0xBF5000FF;
        drawRect(x, y, x + tooltipWidth, y + 1, border);
        drawRect(x, y + tooltipHeight - 1, x + tooltipWidth, y + tooltipHeight, border);
        drawRect(x, y + 1, x + 1, y + tooltipHeight - 1, border);
        drawRect(x + tooltipWidth - 1, y + 1, x + tooltipWidth, y + tooltipHeight - 1, border);
        fontRenderer.drawString(first, x + padding, y + padding, 0xFFDCDCDC);
        fontRenderer.drawString(second, x + padding, y + padding + lineStep, 0xFFB48CFF);
        GlStateManager.enableDepth();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    private void drawOverlayIcon() {
        int x = overlay.x + 4;
        int y = overlay.y + 4;
        int frame = overlay.selected ? 0xFF66548F : 0xFF555769;
        int point = overlay.selected ? 0xFF387D73 : frame;
        drawRect(x, y, x + 4, y + 1, frame);
        drawRect(x, y, x + 1, y + 4, frame);
        drawRect(x + 6, y, x + 10, y + 1, frame);
        drawRect(x + 9, y, x + 10, y + 4, frame);
        drawRect(x, y + 6, x + 1, y + 10, frame);
        drawRect(x, y + 9, x + 4, y + 10, frame);
        drawRect(x + 9, y + 6, x + 10, y + 10, frame);
        drawRect(x + 6, y + 9, x + 10, y + 10, frame);
        drawRect(x + 4, y + 4, x + 6, y + 6, point);
    }

    @Override
    protected void actionPerformed(GuiButton button) throws IOException {
        switch (button.id) {
            case OPEN_BANDS:
                pendingPage = Page.BANDS;
                break;
            case OPEN_CONNECTIONS:
                pendingPage = Page.CONNECTIONS;
                break;
            case RESCAN:
                TransmitterPackets.rescan(menu.windowId);
                break;
            case CLEAR_BAND:
                TransmitterPackets.selectBand(menu.windowId, null);
                break;
            case PREVIOUS:
            case NEXT:
                turnPage(button.id == NEXT ? 1 : -1);
                break;
            case BACK:
                pendingPage = Page.MAIN;
                break;
            default:
                if (button.id >= 0 && button.id < SETTING_COUNT) {
                    mc.playerController.sendEnchantPacket(menu.windowId, button.id);
                } else if (button.id >= FIRST_ROW && button.id < FIRST_ROW + TransmitterPackets.ROWS) {
                    int index = button.id - FIRST_ROW;
                    NBTTagList entries = getRows();
                    if (index >= entries.tagCount()) {
                        break;
                    }
                    NBTTagCompound row = entries.getCompoundTagAt(index);
                    if (page == Page.CONNECTIONS) {
                        TransmitterTarget target = TransmitterTarget.read(row, "Target");
                        if (target != null) {
                            TransmitterPackets.disconnect(menu.windowId, target);
                        }
                    }
                }
                break;
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE && page != Page.MAIN) {
            showPage(Page.MAIN);
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (overlay.mousePressed(mc, mouseX, mouseY)) {
            if (mouseButton == 0) {
                overlay.playPressSound(mc.getSoundHandler());
                TransmitterOverlay.toggle(origin);
            }
            overlayPressed = true;
            return;
        }
        if (page == Page.MAIN && mouseButton == 0
                && mouseX >= guiLeft + 37 && mouseX < guiLeft + 135
                && mouseY >= guiTop + 22 && mouseY < guiTop + 38) {
            pendingPage = Page.BANDS;
        }
        if (mouseButton == 0 && page == Page.BANDS && menu.getSnapshot().getBoolean("Editable")) {
            NBTTagList entries = getRows();
            int index = listRowAt(mouseX - guiLeft, mouseY - guiTop, BAND_ROW_RIGHT, entries);
            if (index >= 0) {
                NBTTagCompound row = entries.getCompoundTagAt(index);
                if (row.hasUniqueId("Band")) {
                    mc.getSoundHandler().playSound(PositionedSoundRecord.getMasterRecord(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    TransmitterPackets.selectBand(menu.windowId, row.getUniqueId("Band"));
                    showPage(Page.MAIN);
                    return;
                }
            }
        }
        if (mouseButton == 0 && page == Page.CONNECTIONS
                && highlightCoordinate(mouseX - guiLeft, mouseY - guiTop)) {
            mc.player.closeScreen();
            return;
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
        if (pendingPage != null) {
            Page target = pendingPage;
            pendingPage = null;
            showPage(target);
        }
    }

    private boolean highlightCoordinate(int x, int y) {
        NBTTagList entries = getRows();
        int index = connectionRowAt(x, y, entries);
        if (index < 0) {
            lastCoordinate = null;
            return false;
        }

        TransmitterTarget target = TransmitterTarget.read(entries.getCompoundTagAt(index), "Target");
        long now = System.nanoTime();
        if (target != null && target.equals(lastCoordinate) && now - lastCoordinateClick <= 400_000_000L) {
            TransmitterOverlay.highlight(target.pos);
            lastCoordinate = null;
            return true;
        }

        lastCoordinate = target;
        lastCoordinateClick = now;
        return false;
    }

    private static int connectionRowAt(int x, int y, NBTTagList entries) {
        return listRowAt(x, y, CONNECTION_ROW_RIGHT, entries);
    }

    private static int listRowAt(int x, int y, int right, NBTTagList entries) {
        if (x < ROW_LEFT || x >= right || y < ROW_TOP) {
            return -1;
        }
        int offset = y - ROW_TOP;
        int index = offset / ROW_STEP;
        return index < entries.tagCount() && offset % ROW_STEP < ROW_HEIGHT ? index : -1;
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (page != Page.CONNECTIONS || wheel == 0) {
            return;
        }
        int x = Mouse.getEventX() * width / mc.displayWidth - guiLeft;
        int y = height - Mouse.getEventY() * height / mc.displayHeight - 1 - guiTop;
        if (x >= 7 && x < 169 && y >= 40 && y < 105) {
            turnPage(wheel > 0 ? -1 : 1);
        }
    }

    private void turnPage(int direction) {
        NBTTagCompound data = menu.getSnapshot();
        if (data.getInteger("Kind") != page.ordinal()) {
            return;
        }
        int last = Math.max(0, data.getInteger("Pages") - 1);
        int current = requestedPage < 0 ? data.getInteger("Page") : Math.min(requestedPage, last);
        int nextPage = Math.max(0, Math.min(last, current + direction));
        if (nextPage != current) {
            requestedPage = nextPage;
            TransmitterPackets.view(menu.windowId, page.ordinal(), nextPage);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (overlayPressed) {
            overlayPressed = false;
            return;
        }
        super.mouseReleased(mouseX, mouseY, state);
    }

    private void showPage(Page page) {
        this.page = page;
        requestedPage = -1;
        lastCoordinate = null;
        TransmitterPackets.view(menu.windowId, page.ordinal(), 0);
        initGui();
    }

    private NBTTagList getRows() {
        NBTTagCompound data = menu.getSnapshot();
        return data.getInteger("Kind") == page.ordinal() ? data.getTagList("Rows", 10) : new NBTTagList();
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        mc.getTextureManager().bindTexture(BACKGROUND);
        drawTexturedModalRect(guiLeft, guiTop, 0, 0, xSize, ySize);

        if (page != Page.MAIN) {
            drawRect(guiLeft + 6, guiTop + 20, guiLeft + 171, guiTop + 132, PANEL_COLOR);
            drawRect(guiLeft + 7, guiTop + 40, guiLeft + 169, guiTop + 105, 0xFF84869B);
            drawRect(guiLeft + 8, guiTop + 41, guiLeft + 168, guiTop + 104, 0xFFDBDCE6);
            return;
        }

        drawRect(guiLeft + 7, guiTop + 97, guiLeft + 86, guiTop + 131, PANEL_COLOR);
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        fontRenderer.drawString(I18n.format("tile.ae2_wireless_extensions.wireless_signal_generator.name"), 8, 7, TEXT);
        fontRenderer.drawString(I18n.format("container.inventory"), 8, 133, TEXT);
        NBTTagCompound data = menu.getSnapshot();
        boolean online = data.getBoolean("Online");
        String status = I18n.format(KEY + (online ? "online" : "offline"));
        int statusX = 168 - fontRenderer.getStringWidth(status);
        drawRect(statusX - 9, 8, statusX - 4, 13, online ? 0xFF63A996 : 0xFF9396AA);
        fontRenderer.drawString(status, statusX, 7, SECONDARY);

        if (page != Page.MAIN) {
            label(page == Page.BANDS ? "bands" : "connections", 8, 26);
            NBTTagList entries = getRows();
            if (entries.tagCount() == 0 && data.getInteger("Kind") == page.ordinal()) {
                String empty = page == Page.CONNECTIONS ? "no_connections"
                        : (data.getBoolean("YmSupported") ? "no_bands" : "ym_unavailable");
                centered(I18n.format(KEY + empty),
                        8, 69, 160, SECONDARY);
            }
            int x = mouseX - guiLeft;
            int y = mouseY - guiTop;
            if (page == Page.CONNECTIONS) {
                drawConnectionRows(entries, x, y);
            } else {
                drawBandRows(data, entries, x, y);
            }
            if (data.getInteger("Kind") == page.ordinal()) {
                String pages = (data.getInteger("Page") + 1) + "/" + data.getInteger("Pages");
                centered(pages, 26, 114, 38, SECONDARY);
            }
            return;
        }

        label("band", 8, 26);
        boolean hasBand = data.hasUniqueId("Band");
        String input = hasBand ? data.getString("BandName") : I18n.format(KEY + "wired_input");
        fontRenderer.drawString(fontRenderer.trimStringToWidth(input, 87), 45, 26, ACCENT);
        int total = data.getInteger("Capacity");
        int used = data.getInteger("Used");
        int remaining = data.getInteger("Remaining");
        centered(I18n.format(KEY + "channel_total"), 8, 47, 53, SECONDARY);
        centered(I18n.format(KEY + "used"), 62, 47, 53, ACCENT);
        centered(I18n.format(KEY + "remaining"), 116, 47, 52, SECONDARY);
        centered(capacityLabel(total), 8, 58, 53, TEXT);
        centered(capacityLabel(used), 62, 58, 53, ACCENT);
        centered(capacityLabel(remaining), 116, 58, 52, TEXT);

        label("requested", 8, 79);
        centered(Integer.toString(menu.getRequestedChannels()), 94, 79, 25, ACCENT);
        label("range", 8, 100);
        int radius = menu.getRadius();
        centered(Integer.toString(radius), 60, 100, 25, TEXT);
    }

    private static String capacityLabel(int count) {
        if (count < 0) {
            return "--";
        }
        return count == Integer.MAX_VALUE ? "\u221E" : Integer.toString(count);
    }

    private void drawConnectionRows(NBTTagList entries, int mouseX, int mouseY) {
        int hovered = connectionRowAt(mouseX, mouseY, entries);
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound entry = entries.getCompoundTagAt(i);
            TransmitterTarget target = TransmitterTarget.read(entry, "Target");
            if (target == null) {
                continue;
            }
            int y = ROW_TOP + i * ROW_STEP;
            if (i == hovered) {
                drawRect(ROW_LEFT, y, CONNECTION_ROW_RIGHT, y + ROW_HEIGHT, ROW_HOVER);
            }
            ItemStack stack = new ItemStack(entry.getCompoundTag("Item"));
            String name = stack.isEmpty() ? coordinates(target.pos) : stack.getDisplayName();
            fontRenderer.drawString(fontRenderer.trimStringToWidth(name, CONNECTION_ROW_RIGHT - ROW_TEXT_X - 2),
                    ROW_TEXT_X, y + 3, TEXT);
        }
    }

    private void drawBandRows(NBTTagCompound data, NBTTagList entries, int mouseX, int mouseY) {
        int hovered = listRowAt(mouseX, mouseY, BAND_ROW_RIGHT, entries);
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound entry = entries.getCompoundTagAt(i);
            int y = ROW_TOP + i * ROW_STEP;
            boolean selected = data.hasUniqueId("Band") && data.getUniqueId("Band").equals(entry.getUniqueId("Band"));
            if (selected) {
                drawRect(ROW_LEFT, y, BAND_ROW_RIGHT, y + ROW_HEIGHT, ROW_SELECTED);
                drawRect(ROW_LEFT, y, ROW_LEFT + 2, y + ROW_HEIGHT, 0xFF564583);
            } else if (i == hovered) {
                drawRect(ROW_LEFT, y, BAND_ROW_RIGHT, y + ROW_HEIGHT, ROW_HOVER);
            }
            int remaining = entry.hasKey("Remaining", 3) ? entry.getInteger("Remaining") : -1;
            String label = remaining >= 0 ? "[" + remaining + "]" : "[--]";
            int labelX = BAND_ROW_RIGHT - 4 - fontRenderer.getStringWidth(label);
            String name = fontRenderer.trimStringToWidth(entry.getString("Name"), Math.max(0, labelX - ROW_TEXT_X - 5));
            fontRenderer.drawString(name, ROW_TEXT_X, y + 3, selected ? ACCENT : TEXT);
            fontRenderer.drawString(label, labelX, y + 3, SECONDARY);
        }
    }

    private void label(String key, int x, int y) {
        fontRenderer.drawString(I18n.format(KEY + key), x, y, SECONDARY);
    }

    private void centered(String text, int x, int y, int width, int color) {
        fontRenderer.drawString(text, x + (width - fontRenderer.getStringWidth(text)) / 2, y, color);
    }

    private static final class PanelButton extends GuiButton {

        private boolean selected;

        PanelButton(int id, int x, int y, int width, int height, String label) {
            super(id, x, y, width, height, label);
        }

        @Override
        public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!visible) {
                return;
            }

            hovered = mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
            int face = 0xFFD5D6E1;
            if (selected) {
                face = 0xFFE7E0F1;
            } else if (hovered && enabled) {
                face = 0xFFE5E1F1;
            }
            drawRect(x, y, x + width, y + height, 0xFF77798E);
            drawRect(x + 1, y + 1, x + width - 1, y + height - 1, face);
            drawRect(x + 1, y + 1, x + width - 1, y + 2, 0xFFF4F5FA);
            drawRect(x + 1, y + 1, x + 2, y + height - 1, 0xFFE7E8F0);
            drawRect(x + 1, y + height - 2, x + width - 1, y + height - 1,
                    selected ? 0xFF9279B6 : 0xFFA4A6BA);
            int textColor = enabled ? (selected ? ACCENT : TEXT) : 0x898BA1;
            int textY = y + (height - 8) / 2 + 1;
            int textX = x + (width - mc.fontRenderer.getStringWidth(displayString)) / 2;
            mc.fontRenderer.drawString(displayString, textX, textY, textColor);
        }
    }
}
