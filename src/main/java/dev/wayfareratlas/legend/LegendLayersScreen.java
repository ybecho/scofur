package dev.wayfareratlas.legend;

import dev.wayfareratlas.cinematic.MapRevealOverlayRenderer;
import dev.wayfareratlas.region.RegionDefinition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;

/**
 * Interactive RPG-styled "图例与图层管理" (Legend &amp; Map Layers Studio) screen.
 *
 * <p>Centralizes visibility, Z-layer ordering, folder hierarchy (create / rename / delete /
 * reorder / collapse / batch-toggle), category reassignment, opacity, icon scale, and locked-icon
 * toggles for BOTH Diorama's native map markers/overlays AND this mod's exploration layers.
 */
public final class LegendLayersScreen extends Screen {
    private static final int HEADER_H = 30;
    private static final int FOOTER_H = 26;
    private static final int FOLDER_ROW_H = 22;
    private static final int LAYER_ROW_H = 24;

    private static final int[] FOLDER_PALETTE = {
        0x4FD6FF, 0xF5B942, 0x6BE08A, 0xC77DFF, 0xFF7B9C, 0x4FE3C1, 0xFFAE52, 0x7BA4FF
    };

    private record TreeRow(boolean isFolder, MapLayerConfig.LayerFolder folder, MapLayerConfig.LayerEntry layer) {}

    private final Screen parent;
    private final MapLayerConfig cfg;

    private int panelX, panelY, panelW, panelH;
    private int treeX, treeY, treeW, treeH;
    private int inspX, inspY, inspW, inspH;

    private final List<TreeRow> visibleRows = new ArrayList<>();
    private int scrollPx;
    private int maxScrollPx;

    private String selectedFolderId;
    private String selectedLayerId;

    // Inspector widgets rebuilt when selection changes
    private EditBox renameBox;

    public LegendLayersScreen(Screen parent) {
        super(Component.translatable("wayfarer_atlas.legend.title"));
        this.parent = parent;
        this.cfg = MapLayerConfig.get();
        this.cfg.syncFromExternalSettings();
        if (!this.cfg.layers.isEmpty()) {
            this.selectedLayerId = this.cfg.layers.get(0).id;
        }
    }

    @Override
    protected void init() {
        this.panelW = Math.min(this.width - 20, 540);
        this.panelH = Math.min(this.height - 20, 356);
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int innerTop = this.panelY + HEADER_H + 4;
        int innerH = this.panelH - HEADER_H - FOOTER_H - 8;
        this.treeW = Math.round((this.panelW - 18) * 0.56F);
        this.treeX = this.panelX + 6;
        this.treeY = innerTop;
        this.treeH = innerH;

        this.inspX = this.treeX + this.treeW + 6;
        this.inspY = innerTop;
        this.inspW = this.panelX + this.panelW - 6 - this.inspX;
        this.inspH = innerH;

        this.rebuildTreeRows();
        this.rebuildLayerWidgets();
    }

    private void rebuildTreeRows() {
        this.visibleRows.clear();
        for (MapLayerConfig.LayerFolder folder : this.cfg.folders) {
            this.visibleRows.add(new TreeRow(true, folder, null));
            if (!folder.collapsed) {
                for (MapLayerConfig.LayerEntry layer : this.cfg.layersInFolderTopFirst(folder.id)) {
                    this.visibleRows.add(new TreeRow(false, folder, layer));
                }
            }
        }
        int totalH = 0;
        for (TreeRow row : this.visibleRows) {
            totalH += row.isFolder() ? FOLDER_ROW_H : LAYER_ROW_H;
        }
        this.maxScrollPx = Math.max(0, totalH - (this.treeH - 22));
        this.scrollPx = Mth.clamp(this.scrollPx, 0, this.maxScrollPx);
    }

    private void rebuildLayerWidgets() {
        this.clearWidgets();
        this.renameBox = null;

        // Top header toolbar buttons (compact, zero overlap with title)
        int btnY = this.panelY + 5;
        int right = this.panelX + this.panelW - 6;

        Button doneBtn = Button.builder(Component.translatable("wayfarer_atlas.legend.done"), b -> this.onClose())
            .bounds(right - 40, btnY, 40, 20).build();
        this.addRenderableWidget(doneBtn);
        right -= 44;

        Button resetBtn = Button.builder(Component.translatable("wayfarer_atlas.legend.reset"), b -> {
            this.cfg.resetDefaults();
            this.selectedFolderId = null;
            if (!this.cfg.layers.isEmpty()) {
                this.selectedLayerId = this.cfg.layers.get(0).id;
            }
            this.rebuildTreeRows();
            this.rebuildLayerWidgets();
        }).bounds(right - 42, btnY, 42, 20).build();
        this.addRenderableWidget(resetBtn);
        right -= 46;

        boolean anyVisible = this.cfg.layers.stream().anyMatch(l -> l.visible);
        Button toggleAllBtn = Button.builder(Component.literal(anyVisible ? "全隐" : "全显"), b -> {
            this.cfg.setAllVisible(!anyVisible);
            this.rebuildLayerWidgets();
        }).bounds(right - 36, btnY, 36, 20).build();
        this.addRenderableWidget(toggleAllBtn);
        right -= 40;

        Button newFolderBtn = Button.builder(Component.literal("+分组"), b -> {
            MapLayerConfig.LayerFolder created = this.cfg.createCustomFolder("自定义分组 " + (this.cfg.folders.size() + 1));
            this.selectedLayerId = null;
            this.selectedFolderId = created.id;
            this.rebuildTreeRows();
            this.scrollPx = this.maxScrollPx;
            this.rebuildLayerWidgets();
        }).bounds(right - 44, btnY, 44, 20).build();
        this.addRenderableWidget(newFolderBtn);

        // Right Inspector Controls
        int ix = this.inspX + 8;
        int iw = this.inspW - 16;

        MapLayerConfig.LayerEntry selLayer = this.selectedLayerId != null ? this.cfg.findLayer(this.selectedLayerId) : null;
        MapLayerConfig.LayerFolder selFolder = this.selectedFolderId != null ? this.cfg.findFolder(this.selectedFolderId) : null;

        if (selLayer != null) {
            int y = this.inspY + 88;
            // 1. Visibility toggle
            boolean effVis = this.cfg.isEffectiveVisible(selLayer);
            this.addRenderableWidget(Button.builder(
                Component.literal(effVis ? "显示状态: 已开启" : (selLayer.visible ? "显示状态: 被分组隐藏" : "显示状态: 已隐藏")),
                b -> {
                    this.cfg.setLayerVisible(selLayer.id, !selLayer.visible);
                    this.rebuildLayerWidgets();
                }
            ).bounds(ix, y, iw, 18).build());
            y += 22;

            // 2. Folder / category reassignment button
            MapLayerConfig.LayerFolder parentFolder = this.cfg.findFolder(selLayer.folderId);
            String folderLabel = parentFolder != null ? parentFolder.name : "默认分组";
            this.addRenderableWidget(Button.builder(
                Component.literal("归属分组: " + trimText(folderLabel, 11) + " ▸"),
                b -> {
                    this.cfg.cycleLayerFolder(selLayer.id);
                    this.rebuildTreeRows();
                    this.rebuildLayerWidgets();
                }
            ).bounds(ix, y, iw, 18).build());
            y += 22;

            // 3. Z-Order controls (置顶 / 上移 / 下移 / 置底)
            int qW = (iw - 6) / 4;
            this.addRenderableWidget(Button.builder(Component.literal("置顶"), b -> {
                this.cfg.bringLayerToTop(selLayer.id);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix, y, qW, 18).build());
            this.addRenderableWidget(Button.builder(Component.literal("上移"), b -> {
                this.cfg.moveLayerZ(selLayer.id, 1);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix + qW + 2, y, qW, 18).build());
            this.addRenderableWidget(Button.builder(Component.literal("下移"), b -> {
                this.cfg.moveLayerZ(selLayer.id, -1);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix + (qW + 2) * 2, y, qW, 18).build());
            this.addRenderableWidget(Button.builder(Component.literal("置底"), b -> {
                this.cfg.sendLayerToBottom(selLayer.id);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix + (qW + 2) * 3, y, iw - (qW + 2) * 3, 18).build());
            y += 24;

            // 4. Mod-layer specific controls: Opacity, Scale, Show Locked
            if (selLayer.isAtlasLayer()) {
                int halfW = (iw - 4) / 2;
                this.addRenderableWidget(Button.builder(
                    Component.literal("透明度 -"),
                    b -> {
                        selLayer.opacity = Math.max(20, selLayer.opacity - 10);
                        this.cfg.applyExternal(selLayer);
                        MapLayerConfig.save();
                        this.rebuildLayerWidgets();
                    }
                ).bounds(ix, y, halfW, 18).build());
                this.addRenderableWidget(Button.builder(
                    Component.literal("透明度 + (" + selLayer.opacity + "%)"),
                    b -> {
                        selLayer.opacity = Math.min(100, selLayer.opacity + 10);
                        this.cfg.applyExternal(selLayer);
                        MapLayerConfig.save();
                        this.rebuildLayerWidgets();
                    }
                ).bounds(ix + halfW + 4, y, iw - halfW - 4, 18).build());
                y += 22;

                if (selLayer.supportsIconScale()) {
                    this.addRenderableWidget(Button.builder(
                        Component.literal("缩放 -"),
                        b -> {
                            selLayer.iconScale = Math.max(70, selLayer.iconScale - 10);
                            MapLayerConfig.save();
                            this.rebuildLayerWidgets();
                        }
                    ).bounds(ix, y, halfW, 18).build());
                    this.addRenderableWidget(Button.builder(
                        Component.literal("缩放 + (" + selLayer.iconScale + "%)"),
                        b -> {
                            selLayer.iconScale = Math.min(160, selLayer.iconScale + 10);
                            MapLayerConfig.save();
                            this.rebuildLayerWidgets();
                        }
                    ).bounds(ix + halfW + 4, y, iw - halfW - 4, 18).build());
                    y += 22;

                    if (selLayer.isRegionIconLayer()) {
                        this.addRenderableWidget(Button.builder(
                            Component.literal(selLayer.showLocked ? "未激活灰标: 显示" : "未激活灰标: 隐藏"),
                            b -> {
                                selLayer.showLocked = !selLayer.showLocked;
                                MapLayerConfig.save();
                                this.rebuildLayerWidgets();
                            }
                        ).bounds(ix, y, iw, 18).build());
                        y += 22;
                    }
                }
            }

            // 5. Rename layer
            int boxW = iw - 42;
            this.renameBox = new EditBox(this.font, ix, y, boxW, 18, Component.literal("名称"));
            this.renameBox.setMaxLength(24);
            this.renameBox.setValue(selLayer.name);
            this.addRenderableWidget(this.renameBox);
            this.addRenderableWidget(Button.builder(Component.literal("改名"), b -> {
                if (this.renameBox != null && !this.renameBox.getValue().isBlank()) {
                    selLayer.name = this.renameBox.getValue().trim();
                    MapLayerConfig.save();
                    this.rebuildLayerWidgets();
                }
            }).bounds(ix + boxW + 4, y, 38, 18).build());
        } else if (selFolder != null) {
            int y = this.inspY + 72;
            this.addRenderableWidget(Button.builder(
                Component.literal(selFolder.visible ? "整组显示: 开启" : "整组显示: 隐藏"),
                b -> {
                    this.cfg.setFolderVisible(selFolder.id, !selFolder.visible);
                    this.rebuildLayerWidgets();
                }
            ).bounds(ix, y, iw, 18).build());
            y += 22;

            int halfW = (iw - 4) / 2;
            this.addRenderableWidget(Button.builder(Component.literal("分组上移"), b -> {
                this.cfg.moveFolder(selFolder.id, -1);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix, y, halfW, 18).build());
            this.addRenderableWidget(Button.builder(Component.literal("分组下移"), b -> {
                this.cfg.moveFolder(selFolder.id, 1);
                this.rebuildTreeRows();
                this.rebuildLayerWidgets();
            }).bounds(ix + halfW + 4, y, iw - halfW - 4, 18).build());
            y += 22;

            this.addRenderableWidget(Button.builder(Component.literal("切换分组色标"), b -> {
                int nextIdx = 0;
                for (int i = 0; i < FOLDER_PALETTE.length; i++) {
                    if (FOLDER_PALETTE[i] == selFolder.colorRgb) {
                        nextIdx = (i + 1) % FOLDER_PALETTE.length;
                        break;
                    }
                }
                selFolder.colorRgb = FOLDER_PALETTE[nextIdx];
                MapLayerConfig.save();
            }).bounds(ix, y, iw, 18).build());
            y += 24;

            int boxW = iw - 42;
            this.renameBox = new EditBox(this.font, ix, y, boxW, 18, Component.literal("分组名"));
            this.renameBox.setMaxLength(22);
            this.renameBox.setValue(selFolder.name);
            this.addRenderableWidget(this.renameBox);
            this.addRenderableWidget(Button.builder(Component.literal("改名"), b -> {
                if (this.renameBox != null && !this.renameBox.getValue().isBlank()) {
                    this.cfg.renameFolder(selFolder.id, this.renameBox.getValue());
                    this.rebuildTreeRows();
                    this.rebuildLayerWidgets();
                }
            }).bounds(ix + boxW + 4, y, 38, 18).build());
            y += 24;

            if (!selFolder.builtin) {
                this.addRenderableWidget(Button.builder(Component.literal("删除此自定义分组"), b -> {
                    this.cfg.deleteCustomFolder(selFolder.id);
                    this.selectedFolderId = null;
                    if (!this.cfg.layers.isEmpty()) {
                        this.selectedLayerId = this.cfg.layers.get(0).id;
                    }
                    this.rebuildTreeRows();
                    this.rebuildLayerWidgets();
                }).bounds(ix, y, iw, 18).build());
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Soft dimmed backdrop
        graphics.fill(0, 0, this.width, this.height, 0xB8090D14);

        // Main outer RPG slate frame with antique-gold accent border
        drawFramedPanel(graphics, this.panelX, this.panelY, this.panelW, this.panelH, 0xF2101622, 0xD0C8A458);

        // Header strip (concise title, zero collision with right toolbar)
        graphics.fill(this.panelX + 1, this.panelY + 1, this.panelX + this.panelW - 1, this.panelY + HEADER_H, 0xFF172030);
        graphics.fill(this.panelX + 1, this.panelY + HEADER_H, this.panelX + this.panelW - 1, this.panelY + HEADER_H + 1, 0x80C8A458);
        graphics.drawString(this.font, "✦ 图例与图层", this.panelX + 10, this.panelY + 11, 0xFFFFF4D6, true);

        // Left Tree Panel
        drawFramedPanel(graphics, this.treeX, this.treeY, this.treeW, this.treeH, 0xE60C111B, 0x604D607C);
        graphics.fill(this.treeX + 1, this.treeY + 1, this.treeX + this.treeW - 1, this.treeY + 18, 0xFF141C2B);
        graphics.drawString(this.font, "图层树 (上层优先绘制 · 滚轮滚动)", this.treeX + 7, this.treeY + 5, 0xFF9EB4D2, false);
        this.renderLayerTree(graphics, mouseX, mouseY);

        // Right Inspector Panel
        drawFramedPanel(graphics, this.inspX, this.inspY, this.inspW, this.inspH, 0xE60D131F, 0x604D607C);
        graphics.fill(this.inspX + 1, this.inspY + 1, this.inspX + this.inspW - 1, this.inspY + 18, 0xFF141C2B);
        graphics.drawString(this.font, "图例预览与图层属性", this.inspX + 8, this.inspY + 5, 0xFFE5C97B, false);
        this.renderInspectorHeader(graphics);

        // Footer guidance strip
        int footY = this.panelY + this.panelH - FOOTER_H;
        graphics.fill(this.panelX + 1, footY, this.panelX + this.panelW - 1, footY + 1, 0x504D607C);
        graphics.drawString(
            this.font,
            "提示: 点击左侧 ◉ 快速开关 | ↑/↓ 实时改图层上下顺序 | 右侧可改归属分组与新建文件夹",
            this.panelX + 10, footY + 9, 0xFF8B9CB4, false
        );

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderLayerTree(GuiGraphics graphics, int mouseX, int mouseY) {
        int listX = this.treeX + 2;
        int listY = this.treeY + 20;
        int listW = this.treeW - 8;
        int listH = this.treeH - 22;

        graphics.enableScissor(listX, listY, listX + listW + 4, listY + listH);
        int curY = listY - this.scrollPx;

        for (TreeRow row : this.visibleRows) {
            int rowH = row.isFolder() ? FOLDER_ROW_H : LAYER_ROW_H;
            if (curY + rowH >= listY && curY <= listY + listH) {
                boolean hovered = mouseX >= listX && mouseX <= listX + listW && mouseY >= Math.max(listY, curY) && mouseY < Math.min(listY + listH, curY + rowH);
                if (row.isFolder()) {
                    this.renderFolderRow(graphics, row.folder(), listX, curY, listW, rowH, hovered);
                } else {
                    this.renderLayerRow(graphics, row.layer(), listX, curY, listW, rowH, hovered);
                }
            }
            curY += rowH;
        }
        graphics.disableScissor();

        // Scrollbar thumb
        if (this.maxScrollPx > 0) {
            int trackX = this.treeX + this.treeW - 5;
            graphics.fill(trackX, listY, trackX + 3, listY + listH, 0x40263448);
            int thumbH = Math.max(20, (int) ((float) listH * listH / (listH + this.maxScrollPx)));
            int thumbY = listY + (int) ((float) (listH - thumbH) * this.scrollPx / this.maxScrollPx);
            graphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0xCC7FA4D4);
        }
    }

    private void renderFolderRow(
        GuiGraphics graphics,
        MapLayerConfig.LayerFolder folder,
        int x, int y, int w, int h, boolean hovered
    ) {
        boolean selected = folder.id.equals(this.selectedFolderId) && this.selectedLayerId == null;
        int bg = selected ? 0xFF22314A : (hovered ? 0xFF1A2538 : 0xFF151E2D);
        graphics.fill(x, y + 1, x + w, y + h - 1, bg);
        graphics.fill(x, y + 1, x + 3, y + h - 1, 0xFF000000 | folder.colorRgb);
        if (selected) {
            drawBorder(graphics, x, y + 1, w, h - 2, 0xFFE5C46A);
        }

        // Collapse caret
        String caret = folder.collapsed ? "▶" : "▼";
        graphics.drawString(this.font, caret, x + 6, y + 7, 0xFFAEC0D8, false);

        // Mini Jade-style pill toggle switch (20x10)
        drawMiniSwitch(graphics, x + 17, y + 6, folder.visible, folder.visible);

        // Name + count
        int childCount = this.cfg.layersInFolderTopFirst(folder.id).size();
        graphics.drawString(this.font, folder.name, x + 41, y + 7, folder.visible ? 0xFFF2E9D2 : 0xFF7D8696, true);
        graphics.drawString(this.font, "(" + childCount + ")", x + 45 + this.font.width(folder.name), y + 7, 0xFF7C8EA6, false);

        // Right mini up/down buttons
        int btnX = x + w - 30;
        graphics.fill(btnX, y + 4, btnX + 12, y + h - 4, 0x9028364C);
        graphics.drawCenteredString(this.font, "↑", btnX + 6, y + 7, 0xFFD4E2F4);
        graphics.fill(btnX + 14, y + 4, btnX + 26, y + h - 4, 0x9028364C);
        graphics.drawCenteredString(this.font, "↓", btnX + 20, y + 7, 0xFFD4E2F4);
    }

    private void renderLayerRow(
        GuiGraphics graphics,
        MapLayerConfig.LayerEntry layer,
        int x, int y, int w, int h, boolean hovered
    ) {
        boolean selected = layer.id.equals(this.selectedLayerId);
        boolean effVis = this.cfg.isEffectiveVisible(layer);
        int bg = selected ? 0xFF1F334C : (hovered ? 0xFF162133 : 0xFF0F1522);
        graphics.fill(x + 6, y + 1, x + w, y + h - 1, bg);
        if (selected) {
            drawBorder(graphics, x + 6, y + 1, w - 6, h - 2, 0xFF58D4FF);
        }

        // Mini Jade-style pill toggle switch (20x10)
        drawMiniSwitch(graphics, x + 10, y + 7, layer.visible, effVis);

        // 16x16 Legend Icon Preview
        drawLegendSwatch(graphics, layer.iconKind, x + 34, y + 4, 16, effVis);

        // Layer Name
        int nameColor = effVis ? 0xFFF0F4FA : 0xFF6F7A8C;
        graphics.drawString(this.font, trimText(layer.name, 11), x + 54, y + 8, nameColor, false);

        // Source pill + Z-order badge
        int pillRight = x + w - 34;
        String srcTag = layer.isAtlasLayer() ? "图志" : "后端";
        int srcBg = layer.isAtlasLayer() ? 0xAA17495E : 0xAA594418;
        int srcFg = layer.isAtlasLayer() ? 0xFF7BE8FF : 0xFFFFD87D;
        int tagW = this.font.width(srcTag) + 6;
        graphics.fill(pillRight - tagW, y + 6, pillRight, y + 17, srcBg);
        graphics.drawString(this.font, srcTag, pillRight - tagW + 3, y + 8, srcFg, false);

        String zTag = "Z" + layer.zOrder;
        graphics.drawString(this.font, zTag, pillRight - tagW - this.font.width(zTag) - 5, y + 8, 0xFF7B8FA8, false);

        // Right Z-order mini ↑ / ↓ buttons
        int btnX = x + w - 30;
        graphics.fill(btnX, y + 4, btnX + 12, y + h - 4, 0x9028364C);
        graphics.drawCenteredString(this.font, "↑", btnX + 6, y + 8, 0xFFD4E2F4);
        graphics.fill(btnX + 14, y + 4, btnX + 26, y + h - 4, 0x9028364C);
        graphics.drawCenteredString(this.font, "↓", btnX + 20, y + 8, 0xFFD4E2F4);
    }

    private void renderInspectorHeader(GuiGraphics graphics) {
        int ix = this.inspX + 8;
        int iw = this.inspW - 16;
        int topY = this.inspY + 24;

        MapLayerConfig.LayerEntry selLayer = this.selectedLayerId != null ? this.cfg.findLayer(this.selectedLayerId) : null;
        MapLayerConfig.LayerFolder selFolder = this.selectedFolderId != null ? this.cfg.findFolder(this.selectedFolderId) : null;

        if (selLayer != null) {
            // Preview stage box
            drawFramedPanel(graphics, ix, topY, iw, 58, 0xFF0A0F18, 0x70566A88);
            if (selLayer.isRegionIconLayer()) {
                RegionDefinition.IconType iconType = switch (selLayer.id) {
                    case MapLayerConfig.LAYER_REGION_STATUES -> RegionDefinition.IconType.STATUE;
                    case MapLayerConfig.LAYER_REGION_LANDMARKS -> RegionDefinition.IconType.STAR;
                    default -> RegionDefinition.IconType.TOWER;
                };
                MapRevealOverlayRenderer.blitMedallion(graphics, MapRevealOverlayRenderer.textureFor(iconType, true), ix + 24, topY + 24, 28, 1.0F);
                MapRevealOverlayRenderer.blitMedallion(graphics, MapRevealOverlayRenderer.textureFor(iconType, false), ix + 56, topY + 24, 24, 0.95F);
                graphics.drawString(this.font, "已点亮 / 未激活", ix + 10, topY + 44, 0xFF8EA2BC, false);
            } else {
                drawLegendSwatch(graphics, selLayer.iconKind, ix + 14, topY + 13, 30, this.cfg.isEffectiveVisible(selLayer));
            }

            int tx = selLayer.isRegionIconLayer() ? ix + 78 : ix + 52;
            graphics.drawString(this.font, trimText(selLayer.name, 12), tx, topY + 10, 0xFFFFF4DA, true);
            String srcStr = selLayer.isAtlasLayer() ? "Wayfarer 图层" : "地图后端图层";
            graphics.drawString(this.font, srcStr + " · Z=" + selLayer.zOrder, tx, topY + 24, selLayer.isAtlasLayer() ? 0xFF66DEFF : 0xFFF5C864, false);

            String stratumLabel = switch (this.cfg.stratumFor(selLayer)) {
                case ABOVE_MARKERS -> "层级: 顶层(路径点之上)";
                case MID_MARKERS -> "层级: 中层(雷达之上)";
                case UNDER_MARKERS -> "层级: 底层(标记之下)";
            };
            graphics.drawString(this.font, stratumLabel, tx, topY + 38, 0xFF9BB0CC, false);
        } else if (selFolder != null) {
            drawFramedPanel(graphics, ix, topY, iw, 42, 0xFF0A0F18, 0xFF000000 | selFolder.colorRgb);
            graphics.fill(ix + 1, topY + 1, ix + 6, topY + 41, 0xFF000000 | selFolder.colorRgb);
            graphics.drawString(this.font, "分组: " + selFolder.name, ix + 14, topY + 10, 0xFFFFF4DA, true);
            String kind = selFolder.builtin ? "内置分组 (不可删除)" : "自定义分组";
            graphics.drawString(this.font, kind + " · 共 " + this.cfg.layersInFolderTopFirst(selFolder.id).size() + " 个图层", ix + 14, topY + 25, 0xFF8FA4C0, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int listX = this.treeX + 2;
            int listY = this.treeY + 20;
            int listW = this.treeW - 8;
            int listH = this.treeH - 22;

            if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY <= listY + listH) {
                int curY = listY - this.scrollPx;
                for (TreeRow row : this.visibleRows) {
                    int rowH = row.isFolder() ? FOLDER_ROW_H : LAYER_ROW_H;
                    if (mouseY >= curY && mouseY < curY + rowH) {
                        playClick();
                        int btnX = listX + listW - 30;
                        if (row.isFolder()) {
                            MapLayerConfig.LayerFolder f = row.folder();
                            if (mouseX >= btnX && mouseX < btnX + 13) {
                                this.cfg.moveFolder(f.id, -1);
                            } else if (mouseX >= btnX + 13 && mouseX <= btnX + 27) {
                                this.cfg.moveFolder(f.id, 1);
                            } else if (mouseX >= listX + 4 && mouseX < listX + 16) {
                                f.collapsed = !f.collapsed;
                                MapLayerConfig.save();
                            } else if (mouseX >= listX + 16 && mouseX < listX + 38) {
                                this.cfg.setFolderVisible(f.id, !f.visible);
                            } else {
                                this.selectedLayerId = null;
                                this.selectedFolderId = f.id;
                            }
                        } else {
                            MapLayerConfig.LayerEntry l = row.layer();
                            if (mouseX >= btnX && mouseX < btnX + 13) {
                                this.cfg.moveLayerZ(l.id, 1);
                            } else if (mouseX >= btnX + 13 && mouseX <= btnX + 27) {
                                this.cfg.moveLayerZ(l.id, -1);
                            } else if (mouseX >= listX + 8 && mouseX < listX + 32) {
                                this.cfg.setLayerVisible(l.id, !l.visible);
                            } else {
                                this.selectedFolderId = null;
                                this.selectedLayerId = l.id;
                            }
                        }
                        this.rebuildTreeRows();
                        this.rebuildLayerWidgets();
                        return true;
                    }
                    curY += rowH;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= this.treeX && mouseX <= this.treeX + this.treeW && mouseY >= this.treeY && mouseY <= this.treeY + this.treeH) {
            this.scrollPx = Mth.clamp(this.scrollPx - (int) (delta * 20), 0, this.maxScrollPx);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        MapLayerConfig.save();
        Minecraft.getInstance().setScreen(this.parent);
    }

    private static void drawLegendSwatch(GuiGraphics graphics, String kind, int x, int y, int size, boolean active) {
        float alpha = active ? 1.0F : 0.42F;
        ResourceLocation tex = switch (kind) {
            case "tower" -> MapRevealOverlayRenderer.textureFor(RegionDefinition.IconType.TOWER, active);
            case "statue" -> MapRevealOverlayRenderer.textureFor(RegionDefinition.IconType.STATUE, active);
            case "obelisk" -> MapRevealOverlayRenderer.textureFor(RegionDefinition.IconType.OBELISK, active);
            case "star" -> MapRevealOverlayRenderer.textureFor(RegionDefinition.IconType.STAR, active);
            case "lore_book" -> MapRevealOverlayRenderer.textureForKind("lore_book", true);
            case "holotext" -> MapRevealOverlayRenderer.textureForKind("holotext", true);
            case "collectible" -> MapRevealOverlayRenderer.textureForKind("collectible", true);
            default -> dev.wayfareratlas.pins.ExternalIconLoader.get(kind);
        };
        if (tex != null) {
            MapRevealOverlayRenderer.blitMedallion(graphics, tex, x + size * 0.5F, y + size * 0.5F, size, alpha);
            return;
        }

        // Crisp styled vector legend badge for overlays & Diorama native markers
        int dimMask = active ? 0xFF000000 : 0x78000000;
        graphics.fill(x, y, x + size, y + size, 0xCC182232);
        drawBorder(graphics, x, y, size, size, active ? 0xCC7B92B2 : 0x6048566B);

        int pad = Math.max(2, size / 5);
        switch (kind) {
            case "border_mask" -> {
                graphics.fill(x + pad, y + pad, x + size - pad, y + size - pad, dimMask | 0xA8C6E8);
                graphics.fill(x + pad + 2, y + pad + 2, x + size - pad - 2, y + size - pad - 2, 0xFF284862);
            }
            case "heatmap" -> {
                graphics.fill(x + pad, y + pad, x + size / 2, y + size - pad, dimMask | 0x3BD694);
                graphics.fill(x + size / 2, y + pad, x + size - pad, y + size - pad, dimMask | 0xFF6B3D);
            }
            case "waypoint" -> {
                graphics.fill(x + size / 2 - 2, y + pad, x + size / 2 + 2, y + size - pad, dimMask | 0xF5C242);
                graphics.fill(x + pad, y + size / 2 - 2, x + size - pad, y + size / 2 + 2, dimMask | 0xF5C242);
            }
            case "death" -> graphics.fill(x + pad + 1, y + pad + 1, x + size - pad - 1, y + size - pad - 1, dimMask | 0xE85252);
            case "bed" -> graphics.fill(x + pad, y + size / 2 - 2, x + size - pad, y + size / 2 + 3, dimMask | 0xE86C78);
            case "portal" -> graphics.fill(x + pad + 1, y + pad, x + size - pad - 1, y + size - pad, dimMask | 0xB85CFF);
            case "radar" -> {
                graphics.fill(x + pad, y + pad, x + pad + 3, y + pad + 3, dimMask | 0x62E884);
                graphics.fill(x + size - pad - 3, y + size - pad - 3, x + size - pad, y + size - pad, dimMask | 0xFF6E6E);
            }
            case "drawing" -> graphics.fill(x + pad, y + size / 2 - 1, x + size - pad, y + size / 2 + 2, dimMask | 0x6CE4FF);
            case "claim" -> drawBorder(graphics, x + pad, y + pad, size - pad * 2, size - pad * 2, dimMask | 0x72E08A);
            case "world_border" -> drawBorder(graphics, x + pad, y + pad, size - pad * 2, size - pad * 2, dimMask | 0xFF5A5A);
            case "slime" -> graphics.fill(x + pad, y + pad, x + size - pad, y + size - pad, dimMask | 0x6CE05A);
            case "grid" -> {
                graphics.fill(x + size / 2, y + 2, x + size / 2 + 1, y + size - 2, dimMask | 0x9CB2CE);
                graphics.fill(x + 2, y + size / 2, x + size - 2, y + size / 2 + 1, dimMask | 0x9CB2CE);
            }
            default -> graphics.fill(x + pad, y + pad, x + size - pad, y + size - pad, dimMask | 0x8AA4C8);
        }
    }

    private static void drawFramedPanel(GuiGraphics g, int x, int y, int w, int h, int bg, int border) {
        g.fill(x, y, x + w, y + h, bg);
        drawBorder(g, x, y, w, h, border);
    }

    private static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static String trimText(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    private static void drawMiniSwitch(GuiGraphics g, int x, int y, boolean on, boolean effective) {
        int w = 20, h = 10;
        int track = !on ? 0xFF434C5C : (effective ? 0xFF26B882 : 0xFF8C7B48);
        int border = !on ? 0xFF5D687B : (effective ? 0xFF4CE0A8 : 0xFFB09B5A);
        g.fill(x + 1, y, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + w, y + h - 1, border);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, track);
        int kx = on ? (x + w - 8) : (x + 2);
        g.fill(kx, y + 2, kx + 6, y + 8, 0xFFF5F8FC);
    }

    private static void playClick() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}
