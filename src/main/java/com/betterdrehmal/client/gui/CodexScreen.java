package com.betterdrehmal.client.gui;

import com.betterdrehmal.BetterDrehmalClient;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.ClientProfileStorage;
import com.betterdrehmal.data.PlayerCodexData;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.*;

public class CodexScreen extends Screen {
    private static final int WIN_W = 360;
    private static final int WIN_H = 224;

    private int activeTab = 0;
    private int winX, winY;

    private String activeAdvCategory = "path";
    private int advScrollY = 0;

    private TextFieldWidget searchField;
    private String libraryView = "STORY";
    private String libraryFilter = "ALL";
    private boolean hideReadToggle = false;
    private boolean continuousMode = true;
    private int listScroll = 0;
    private int readerScroll = 0;
    private String selectedEntryId = null;

    private List<Text> pendingTooltip = null;

    public CodexScreen() {
        super(Text.literal("德雷马尔行者手记"));
    }

    @Override
    protected void init() {
        this.winX = (this.width - WIN_W) / 2;
        this.winY = (this.height - WIN_H) / 2 + 8;
        rebuildWidgets();
    }

    private void rebuildWidgets() {
        this.clearChildren();

        this.addDrawableChild(ButtonWidget.builder(Text.literal("关闭 (Esc)"), btn -> this.close())
                .dimensions(winX + WIN_W - 76, winY + WIN_H - 22, 68, 16)
                .build());

        if (activeTab == 0) {
            this.addDrawableChild(ButtonWidget.builder(Text.literal("扫描背包补录"), btn -> BetterDrehmalClient.triggerBackfillScan(this.client))
                    .dimensions(winX + 12, winY + WIN_H - 22, 92, 16)
                    .build());
        } else if (activeTab == 2) {
            String prev = searchField != null ? searchField.getText() : "";
            searchField = new TextFieldWidget(this.textRenderer, winX + 10, winY + 26, 118, 16, Text.literal("搜索已读内容..."));
            searchField.setText(prev);
            searchField.setChangedListener(s -> listScroll = 0);
            this.addDrawableChild(searchField);
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        this.renderBackground(ctx);
        this.pendingTooltip = null;

        drawTopTabs(ctx, mouseX, mouseY);

        ctx.fill(winX, winY, winX + WIN_W, winY + WIN_H, 0xFF5A5A5E);
        ctx.drawBorder(winX, winY, WIN_W, WIN_H, 0xFF1F1F22);
        ctx.fill(winX + 2, winY + 2, winX + WIN_W - 2, winY + 20, 0xFF3E3E42);

        PlayerCodexData data = ClientProfileStorage.getData();
        String titleBar = switch (activeTab) {
            case 1 -> "德雷马尔行者手记 · 成就图谱 (" + data.unlockedAchievements.size() + " / " + CatalogLoader.getAdvancements().size() + ")";
            case 2 -> "德雷马尔行者手记 · 剧情书库 (" + data.entries.size() + " 条已归档)";
            default -> "德雷马尔行者手记 · 总览统计";
        };
        ctx.drawCenteredTextWithShadow(this.textRenderer, titleBar, winX + WIN_W / 2, winY + 7, 0xFFF2E6C9);

        if (activeTab == 0) {
            renderOverviewTab(ctx, data, mouseX, mouseY);
        } else if (activeTab == 1) {
            renderAdvancementsTab(ctx, data, mouseX, mouseY);
        } else {
            renderLibraryTab(ctx, data, mouseX, mouseY);
        }

        super.render(ctx, mouseX, mouseY, delta);
        if (activeTab == 2 && searchField != null && searchField.getText().isEmpty() && !searchField.isFocused()) {
            ctx.drawText(this.textRenderer, "搜索已读内容...", winX + 14, winY + 30, 0xFF888888, false);
        }

        if (pendingTooltip != null && !pendingTooltip.isEmpty()) {
            ctx.drawTooltip(this.textRenderer, pendingTooltip, mouseX, mouseY);
        }
    }

    private void drawTopTabs(DrawContext ctx, int mouseX, int mouseY) {
        String[] names = {"总览统计", "成就图谱", "剧情书库"};
        ItemStack[] icons = {
                new ItemStack(Items.FILLED_MAP),
                new ItemStack(Items.GOLDEN_APPLE),
                new ItemStack(Items.WRITABLE_BOOK)
        };
        int tabW = 84;
        int tabH = 20;
        int startX = winX + 8;
        int tabY = winY - tabH + 1;

        for (int i = 0; i < 3; i++) {
            int tx = startX + i * (tabW + 4);
            boolean selected = (i == activeTab);
            boolean hover = inRect(mouseX, mouseY, tx, tabY, tabW, tabH);
            int bg = selected ? 0xFF7B6939 : (hover ? 0xFF4D4D52 : 0xFF3B3B40);
            int border = selected ? 0xFFE6C365 : 0xFF1F1F22;

            ctx.fill(tx, tabY, tx + tabW, tabY + tabH, bg);
            ctx.drawBorder(tx, tabY, tabW, tabH, border);
            ctx.drawItem(icons[i], tx + 4, tabY + 2);
            ctx.drawTextWithShadow(this.textRenderer, names[i], tx + 24, tabY + 6, selected ? 0xFFFFF4D2 : 0xFFD0D0D0);
        }
    }

    private void renderOverviewTab(DrawContext ctx, PlayerCodexData data, int mouseX, int mouseY) {
        int innerX = winX + 12;
        int innerW = WIN_W - 24;

        int totalTowers = Math.max(1, CommonConfig.get().progression.totalTowers);
        drawProgressRow(ctx, innerX, winY + 30, innerW, "传送塔 " + data.towersActivated + "/" + totalTowers,
                Math.min(1.0, (double) data.towersActivated / totalTowers), 0xFFD4B83A, true, mouseX, mouseY,
                List.of(
                        Text.literal("§6传送网络进度"),
                        Text.literal("§7已点亮传送塔：" + data.towersActivated + " / " + totalTowers),
                        Text.literal("§8每达 25% / 50% / 75% 可回枢纽领取指引")
                ));

        double expPct = data.getExplorationPercent();
        drawProgressRow(ctx, innerX, winY + 56, innerW, "探索度 " + expPct + "%",
                expPct / 100.0, 0xFF3CB5C9, false, mouseX, mouseY,
                List.of(
                        Text.literal("§b大世界踏足率"),
                        Text.literal("§7已踏足网格：" + data.exploredCells.size() + " 块（128x128 格/块）"),
                        Text.literal("§8按实际探索轨迹实时统计，零剧透")
                ));

        int totalAdv = Math.max(1, CatalogLoader.getAdvancements().size());
        drawProgressRow(ctx, innerX, winY + 78, innerW, "成就 " + data.unlockedAchievements.size() + "/" + totalAdv,
                (double) data.unlockedAchievements.size() / totalAdv, 0xFFAD52D4, false, mouseX, mouseY,
                List.of(
                        Text.literal("§d成就完成度"),
                        Text.literal("§7已解锁：" + data.unlockedAchievements.size() + " / " + totalAdv),
                        Text.literal("§8已收录书册 " + data.countBooks() + " 本 · 全息 " + data.countHolotexts() + " 条 · 奇物 " + data.collectedCustomItems.size() + " 件")
                ));

        List<CatalogLoader.RegionDef> regions = CatalogLoader.getRegions();
        int cardW = (innerW - 10) / 2;
        int cardH = 40;
        int startY = winY + 104;
        for (int i = 0; i < Math.min(4, regions.size()); i++) {
            CatalogLoader.RegionDef r = regions.get(i);
            int cx = innerX + (i % 2) * (cardW + 10);
            int cy = startY + (i / 2) * (cardH + 8);
            boolean visited = data.visitedRegions.contains(r.id);

            int bg = !visited ? 0xFF333338 : switch (r.color) {
                case "GREEN" -> 0xFF45662D;
                case "RED" -> 0xFF7D332B;
                case "BLUE" -> 0xFF28507A;
                default -> 0xFF7D6B2A;
            };
            ctx.fill(cx, cy, cx + cardW, cy + cardH, bg);
            ctx.drawBorder(cx, cy, cardW, cardH, visited ? 0xFF9C9C9C : 0xFF222226);

            String title = visited ? r.name : "???";
            String sub = visited ? ("已收录书册: " + data.countBooksInRegion(r.id) + " 本") : "未探索区域";
            ctx.drawTextWithShadow(this.textRenderer, title, cx + 10, cy + 8, visited ? 0xFFFFFFFF : 0xFF888888);
            ctx.drawText(this.textRenderer, sub, cx + 10, cy + 23, visited ? 0xFFE0E0E0 : 0xFF6E6E6E, false);

            if (inRect(mouseX, mouseY, cx, cy, cardW, cardH)) {
                if (visited) {
                    pendingTooltip = List.of(
                            Text.literal("§6" + r.name),
                            Text.literal("§7已踏足该大区，当前归档书册：" + data.countBooksInRegion(r.id) + " 本"),
                            Text.literal("§8区域设计传送塔数：" + r.totalTowers)
                    );
                } else {
                    pendingTooltip = List.of(
                            Text.literal("§7???"),
                            Text.literal("§8尚未踏足此大区，前往探索后解锁统计")
                    );
                }
            }
        }
    }

    private void drawProgressRow(DrawContext ctx, int x, int y, int totalW, String label, double ratio, int barColor,
                                 boolean showNotches, int mouseX, int mouseY, List<Text> tooltip) {
        ctx.drawTextWithShadow(this.textRenderer, label, x, y + 2, 0xFFEAEAEA);
        int barX = x + 98;
        int barW = totalW - 98;
        int barH = 10;
        ctx.fill(barX, y + 2, barX + barW, y + 2 + barH, 0xFF2A2A2E);
        int fillW = (int) Math.round(barW * Math.max(0.0, Math.min(1.0, ratio)));
        if (fillW > 0) {
            ctx.fill(barX + 1, y + 3, barX + fillW - 1, y + 1 + barH, barColor);
        }
        ctx.drawBorder(barX, y + 2, barW, barH, 0xFF18181B);

        if (showNotches) {
            for (int pct : new int[]{25, 50, 75}) {
                int nx = barX + (barW * pct) / 100;
                ctx.fill(nx, y + 2, nx + 1, y + 2 + barH, 0xFF18181B);
                ctx.drawCenteredTextWithShadow(this.textRenderer, pct + "%", nx, y + 13, 0xFFCCCCCC);
            }
        }

        if (inRect(mouseX, mouseY, x, y, totalW, showNotches ? 22 : 14)) {
            pendingTooltip = tooltip;
        }
    }

    private void renderAdvancementsTab(DrawContext ctx, PlayerCodexData data, int mouseX, int mouseY) {
        String[][] cats = {
                {"path", "行者之路"},
                {"lore", "秘典寻踪"},
                {"gear", "兵刃与圣物"},
                {"secrets", "隐秘遗珍"},
                {"camp", "营地与商道"}
        };
        int catX = winX + 8;
        int catY = winY + 26;
        int catW = 74;
        int catH = 22;

        for (int i = 0; i < cats.length; i++) {
            int cy = catY + i * (catH + 4);
            boolean sel = activeAdvCategory.equals(cats[i][0]);
            boolean hover = inRect(mouseX, mouseY, catX, cy, catW, catH);
            ctx.fill(catX, cy, catX + catW, cy + catH, sel ? 0xFF7B6939 : (hover ? 0xFF4B4B50 : 0xFF3A3A3F));
            ctx.drawBorder(catX, cy, catW, catH, sel ? 0xFFE6C365 : 0xFF202024);
            ctx.drawCenteredTextWithShadow(this.textRenderer, cats[i][1], catX + catW / 2, cy + 7, sel ? 0xFFFFF4D2 : 0xFFD0D0D0);
        }

        int canvasX = winX + 88;
        int canvasY = winY + 26;
        int canvasW = WIN_W - 96;
        int canvasH = WIN_H - 54;
        ctx.fill(canvasX, canvasY, canvasX + canvasW, canvasY + canvasH, 0xFF2B2B30);
        ctx.drawBorder(canvasX, canvasY, canvasW, canvasH, 0xFF18181B);

        List<CatalogLoader.AdvancementDef> list = new ArrayList<>();
        for (CatalogLoader.AdvancementDef def : CatalogLoader.getAdvancements()) {
            if (activeAdvCategory.equals(def.category)) {
                list.add(def);
            }
        }

        ctx.enableScissor(canvasX + 1, canvasY + 1, canvasX + canvasW - 1, canvasY + canvasH - 1);
        int cols = 4;
        int cellW = 62;
        int cellH = 44;
        ClientConfig.SpoilerMode mode = ClientConfig.get().getSpoilerMode();

        for (int i = 0; i < list.size(); i++) {
            CatalogLoader.AdvancementDef def = list.get(i);
            int col = i % cols;
            int row = i / cols;
            int nx = canvasX + 10 + col * cellW;
            int ny = canvasY + 10 + row * cellH - advScrollY;

            if (ny + cellH < canvasY || ny > canvasY + canvasH) continue;

            boolean done = data.unlockedAchievements.contains(def.id);
            int frameBg = done ? 0xFF9C7B2A : 0xFF44444A;
            int frameBorder = done ? 0xFFFFE066 : 0xFF222226;

            if (col > 0) {
                ctx.fill(nx - 14, ny + 12, nx, ny + 14, 0xFFCCCCCC);
            }

            ctx.fill(nx, ny, nx + 24, ny + 24, frameBg);
            ctx.drawBorder(nx, ny, 24, 24, frameBorder);

            if (done || mode != ClientConfig.SpoilerMode.NONE) {
                Identifier id = Identifier.tryParse(def.icon);
                Item item = (id != null && Registries.ITEM.containsId(id)) ? Registries.ITEM.get(id) : Items.BOOK;
                ctx.drawItem(new ItemStack(item), nx + 4, ny + 4);
            } else {
                ctx.drawCenteredTextWithShadow(this.textRenderer, "?", nx + 12, ny + 8, 0xFF999999);
            }

            String shortTitle = (done || mode != ClientConfig.SpoilerMode.NONE) ? def.title : "???";
            if (this.textRenderer.getWidth(shortTitle) > 56) {
                shortTitle = this.textRenderer.trimToWidth(shortTitle, 52) + "..";
            }
            ctx.drawCenteredTextWithShadow(this.textRenderer, shortTitle, nx + 12, ny + 27, done ? 0xFFFFE899 : 0xFF999999);

            if (inRect(mouseX, mouseY, canvasX, canvasY, canvasW, canvasH)
                    && inRect(mouseX, mouseY, nx - 4, ny, 56, 38)) {
                pendingTooltip = buildAdvancementTooltip(def, done, mode);
            }
        }
        ctx.disableScissor();
    }

    private List<Text> buildAdvancementTooltip(CatalogLoader.AdvancementDef def, boolean done, ClientConfig.SpoilerMode mode) {
        List<Text> tip = new ArrayList<>();
        if (done) {
            tip.add(Text.literal("§6" + def.title + " §a(已达成)"));
            addWrapped(tip, def.completedDesc, "§f");
        } else {
            if (mode == ClientConfig.SpoilerMode.NONE) {
                tip.add(Text.literal("§7???"));
                tip.add(Text.literal("§8尚未发现，达成后解锁详情"));
            } else if (mode == ClientConfig.SpoilerMode.HINT) {
                tip.add(Text.literal("§e" + def.title));
                addWrapped(tip, def.hintDesc, "§7");
            } else {
                tip.add(Text.literal("§e" + def.title + " §8(未完成)"));
                addWrapped(tip, "完成方式：" + def.guideDesc, "§b");
            }
        }
        return tip;
    }

    private void addWrapped(List<Text> target, String text, String colorPrefix) {
        if (text == null || text.isEmpty()) return;
        int maxChars = 22;
        for (int i = 0; i < text.length(); i += maxChars) {
            target.add(Text.literal(colorPrefix + text.substring(i, Math.min(text.length(), i + maxChars))));
        }
    }

    private void renderLibraryTab(DrawContext ctx, PlayerCodexData data, int mouseX, int mouseY) {
        int leftX = winX + 10;
        int leftW = 118;

        drawSmallBtn(ctx, leftX, winY + 46, 57, 14, "剧情卷宗", "STORY".equals(libraryView), mouseX, mouseY);
        drawSmallBtn(ctx, leftX + 61, winY + 46, 57, 14, "地理区域", "REGION".equals(libraryView), mouseX, mouseY);

        drawSmallBtn(ctx, leftX, winY + 63, 28, 13, "全部", "ALL".equals(libraryFilter), mouseX, mouseY);
        drawSmallBtn(ctx, leftX + 30, winY + 63, 28, 13, "未读", "UNREAD".equals(libraryFilter), mouseX, mouseY);
        drawSmallBtn(ctx, leftX + 60, winY + 63, 28, 13, "全息", "HOLO".equals(libraryFilter), mouseX, mouseY);
        drawSmallBtn(ctx, leftX + 90, winY + 63, 28, 13, "隐藏", "HIDDEN".equals(libraryFilter), mouseX, mouseY);

        drawSmallBtn(ctx, leftX, winY + 79, leftW, 13, hideReadToggle ? "✓ 已隐藏读完的书" : "隐藏已读的书", hideReadToggle, mouseX, mouseY);

        int listY = winY + 95;
        int listH = WIN_H - 122;
        ctx.fill(leftX, listY, leftX + leftW, listY + listH, 0xFF28282C);
        ctx.drawBorder(leftX, listY, leftW, listH, 0xFF18181B);

        List<PlayerCodexData.ArchivedEntry> filtered = getFilteredEntries(data);
        ctx.enableScissor(leftX + 1, listY + 1, leftX + leftW - 1, listY + listH - 1);
        int rowY = listY + 3 - listScroll;
        String lastGroup = "";
        for (PlayerCodexData.ArchivedEntry e : filtered) {
            String group = "STORY".equals(libraryView) ? e.storyline : e.regionName;
            if (!group.equals(lastGroup)) {
                lastGroup = group;
                ctx.drawText(this.textRenderer, "§6▸ " + group, leftX + 4, rowY + 2, 0xFFE6C365, false);
                rowY += 13;
            }
            boolean sel = e.id.equals(selectedEntryId);
            ctx.fill(leftX + 3, rowY, leftX + leftW - 3, rowY + 16, sel ? 0xFF7B6939 : 0xFF3E3E44);
            ctx.drawBorder(leftX + 3, rowY, leftW - 6, 16, sel ? 0xFFE6C365 : 0xFF26262A);
            String prefix = "READ".equals(e.readState) ? "§7" : "§f";
            String star = e.favorite ? "★" : "";
            String label = this.textRenderer.trimToWidth(star + e.title, leftW - 14);
            ctx.drawText(this.textRenderer, prefix + label, leftX + 7, rowY + 4, 0xFFFFFFFF, false);
            rowY += 18;
        }
        ctx.disableScissor();

        int rightX = winX + 134;
        int rightY = winY + 26;
        int rightW = WIN_W - 144;
        int rightH = WIN_H - 52;

        ctx.fill(rightX, rightY, rightX + rightW, rightY + rightH, 0xFFF2E6C9);
        ctx.drawBorder(rightX, rightY, rightW, rightH, 0xFF8C734B);

        PlayerCodexData.ArchivedEntry current = selectedEntryId != null ? data.entries.get(selectedEntryId) : null;
        if (current == null && !filtered.isEmpty()) {
            current = filtered.get(0);
            selectedEntryId = current.id;
        }

        if (current == null) {
            ctx.drawCenteredTextWithShadow(this.textRenderer, "暂无符合条件的已归档书册", rightX + rightW / 2, rightY + rightH / 2 - 4, 0xFF6B5A3E);
            return;
        }

        String metaLine1 = "来源: " + current.sourceCarrier + " · 只读";
        ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth(metaLine1, rightW - 12), rightX + 6, rightY + 5, 0xFF6E5838, false);

        boolean showLoc = ClientConfig.get().showFoundLocation;
        boolean showCoords = ClientConfig.get().shouldShowFoundCoordinates();
        String place = (current.locationName != null && !current.locationName.isBlank()) ? current.locationName : current.regionName;
        String metaLine2;
        if (showLoc && showCoords) {
            String coordPart = " (" + current.x + ", " + current.y + ", " + current.z + ")";
            int maxPlaceW = Math.max(24, (rightW - 12) - this.textRenderer.getWidth("发现于: ") - this.textRenderer.getWidth(coordPart));
            String trimmedPlace = this.textRenderer.getWidth(place) > maxPlaceW ? this.textRenderer.trimToWidth(place, maxPlaceW - 6) + "…" : place;
            metaLine2 = "发现于: " + trimmedPlace + coordPart;
        } else if (showLoc) {
            metaLine2 = this.textRenderer.trimToWidth("发现于: " + place, rightW - 12);
        } else if (showCoords) {
            metaLine2 = "坐标: (" + current.x + ", " + current.y + ", " + current.z + ")";
        } else {
            metaLine2 = "发现于: 已隐藏";
        }
        ctx.drawText(this.textRenderer, metaLine2, rightX + 6, rightY + 15, 0xFF5A452A, false);

        drawSmallBtn(ctx, rightX + 6, rightY + 27, 46, 13, "连贯长文", continuousMode, mouseX, mouseY);
        drawSmallBtn(ctx, rightX + 55, rightY + 27, 46, 13, "原版分页", !continuousMode, mouseX, mouseY);
        drawSmallBtn(ctx, rightX + 104, rightY + 27, 36, 13, current.favorite ? "★收藏" : "收藏", current.favorite, mouseX, mouseY);
        drawSmallBtn(ctx, rightX + 143, rightY + 27, 46, 13, current.hidden ? "取消隐藏" : "隐藏此书", current.hidden, mouseX, mouseY);

        ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth("§l《" + current.title + "》", rightW - 14), rightX + 8, rightY + 43, 0xFF2B1E10, false);

        int bodyY = rightY + 55;
        int bodyH = rightH - 71;
        ctx.enableScissor(rightX + 4, bodyY, rightX + rightW - 4, bodyY + bodyH);
        String bodyText;
        if (continuousMode) {
            bodyText = current.joinedText();
        } else {
            int pIdx = Math.max(0, Math.min(current.lastPage, Math.max(0, current.pages.size() - 1)));
            bodyText = current.pages.isEmpty() ? "" : current.pages.get(pIdx);
        }
        List<OrderedText> lines = this.textRenderer.wrapLines(Text.literal(bodyText), rightW - 18);
        int ty = bodyY - readerScroll;
        for (OrderedText line : lines) {
            if (ty + 10 >= bodyY && ty <= bodyY + bodyH) {
                ctx.drawText(this.textRenderer, line, rightX + 8, ty, 0xFF3A2A18, false);
            }
            ty += 11;
        }
        ctx.disableScissor();

        int footY = rightY + rightH - 14;
        if (!continuousMode && current.pages.size() > 1) {
            drawSmallBtn(ctx, rightX + 6, footY - 1, 34, 12, "上一页", false, mouseX, mouseY);
            drawSmallBtn(ctx, rightX + 44, footY - 1, 34, 12, "下一页", false, mouseX, mouseY);
            ctx.drawText(this.textRenderer, (current.lastPage + 1) + "/" + current.pages.size(), rightX + 84, footY + 1, 0xFF5A452A, false);
        }
        drawSmallBtn(ctx, rightX + rightW - 56, footY - 1, 50, 12, "READ".equals(current.readState) ? "✓已读" : "标为已读", "READ".equals(current.readState), mouseX, mouseY);
    }

    private List<PlayerCodexData.ArchivedEntry> getFilteredEntries(PlayerCodexData data) {
        String query = searchField != null ? searchField.getText().trim().toLowerCase() : "";
        List<PlayerCodexData.ArchivedEntry> out = new ArrayList<>();
        for (PlayerCodexData.ArchivedEntry e : data.entries.values()) {
            if ("HIDDEN".equals(libraryFilter)) {
                if (!e.hidden) continue;
            } else {
                if (e.hidden) continue;
                if ("UNREAD".equals(libraryFilter) && "READ".equals(e.readState)) continue;
                if ("HOLO".equals(libraryFilter) && !"HOLOTEXT".equals(e.entryType)) continue;
                if (hideReadToggle && "READ".equals(e.readState)) continue;
            }
            if (!query.isEmpty()) {
                boolean match = e.title.toLowerCase().contains(query)
                        || e.storyline.toLowerCase().contains(query)
                        || e.joinedText().toLowerCase().contains(query);
                if (!match) continue;
            }
            out.add(e);
        }
        out.sort(Comparator.comparing(e -> "STORY".equals(libraryView) ? e.storyline : e.regionName));
        return out;
    }

    private void drawSmallBtn(DrawContext ctx, int x, int y, int w, int h, String label, boolean active, int mx, int my) {
        boolean hover = inRect(mx, my, x, y, w, h);
        int bg = active ? 0xFF7B6939 : (hover ? 0xFF55555C : 0xFF424248);
        int border = active ? 0xFFE6C365 : 0xFF202024;
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.drawBorder(x, y, w, h, border);
        ctx.drawCenteredTextWithShadow(this.textRenderer, label, x + w / 2, y + (h - 8) / 2, active ? 0xFFFFF4D2 : 0xFFE0E0E0);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int tabW = 84, tabH = 20, startX = winX + 8, tabY = winY - tabH + 1;
            for (int i = 0; i < 3; i++) {
                int tx = startX + i * (tabW + 4);
                if (inRect(mouseX, mouseY, tx, tabY, tabW, tabH)) {
                    activeTab = i;
                    rebuildWidgets();
                    return true;
                }
            }

            if (activeTab == 1) {
                String[] catIds = {"path", "lore", "gear", "secrets", "camp"};
                for (int i = 0; i < catIds.length; i++) {
                    int cy = winY + 26 + i * 26;
                    if (inRect(mouseX, mouseY, winX + 8, cy, 74, 22)) {
                        activeAdvCategory = catIds[i];
                        advScrollY = 0;
                        return true;
                    }
                }
            } else if (activeTab == 2) {
                if (handleLibraryClick(mouseX, mouseY)) return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean handleLibraryClick(double mx, double my) {
        PlayerCodexData data = ClientProfileStorage.getData();
        int leftX = winX + 10, leftW = 118;

        if (inRect(mx, my, leftX, winY + 46, 57, 14)) { libraryView = "STORY"; listScroll = 0; return true; }
        if (inRect(mx, my, leftX + 61, winY + 46, 57, 14)) { libraryView = "REGION"; listScroll = 0; return true; }

        if (inRect(mx, my, leftX, winY + 63, 28, 13)) { libraryFilter = "ALL"; listScroll = 0; return true; }
        if (inRect(mx, my, leftX + 30, winY + 63, 28, 13)) { libraryFilter = "UNREAD"; listScroll = 0; return true; }
        if (inRect(mx, my, leftX + 60, winY + 63, 28, 13)) { libraryFilter = "HOLO"; listScroll = 0; return true; }
        if (inRect(mx, my, leftX + 90, winY + 63, 28, 13)) { libraryFilter = "HIDDEN"; listScroll = 0; return true; }
        if (inRect(mx, my, leftX, winY + 79, leftW, 13)) { hideReadToggle = !hideReadToggle; listScroll = 0; return true; }

        int listY = winY + 95, listH = WIN_H - 122;
        if (inRect(mx, my, leftX, listY, leftW, listH)) {
            List<PlayerCodexData.ArchivedEntry> filtered = getFilteredEntries(data);
            int rowY = listY + 3 - listScroll;
            String lastGroup = "";
            for (PlayerCodexData.ArchivedEntry e : filtered) {
                String group = "STORY".equals(libraryView) ? e.storyline : e.regionName;
                if (!group.equals(lastGroup)) {
                    lastGroup = group;
                    rowY += 13;
                }
                if (my >= rowY && my <= rowY + 16) {
                    selectedEntryId = e.id;
                    readerScroll = 0;
                    if ("UNREAD".equals(e.readState)) {
                        e.readState = "READING";
                        BetterDrehmalClient.syncBookUpdate(e);
                    }
                    return true;
                }
                rowY += 18;
            }
        }

        PlayerCodexData.ArchivedEntry cur = selectedEntryId != null ? data.entries.get(selectedEntryId) : null;
        if (cur != null) {
            int rightX = winX + 134, rightY = winY + 26, rightW = WIN_W - 144, rightH = WIN_H - 52;
            if (inRect(mx, my, rightX + 6, rightY + 27, 46, 13)) { continuousMode = true; readerScroll = 0; return true; }
            if (inRect(mx, my, rightX + 55, rightY + 27, 46, 13)) { continuousMode = false; readerScroll = 0; return true; }
            if (inRect(mx, my, rightX + 104, rightY + 27, 36, 13)) {
                cur.favorite = !cur.favorite;
                BetterDrehmalClient.syncBookUpdate(cur);
                return true;
            }
            if (inRect(mx, my, rightX + 143, rightY + 27, 46, 13)) {
                cur.hidden = !cur.hidden;
                BetterDrehmalClient.syncBookUpdate(cur);
                if (cur.hidden && !"HIDDEN".equals(libraryFilter)) {
                    selectedEntryId = null;
                }
                return true;
            }

            int footY = rightY + rightH - 14;
            if (!continuousMode && cur.pages.size() > 1) {
                if (inRect(mx, my, rightX + 6, footY - 1, 34, 12) && cur.lastPage > 0) {
                    cur.lastPage--;
                    readerScroll = 0;
                    BetterDrehmalClient.syncBookUpdate(cur);
                    return true;
                }
                if (inRect(mx, my, rightX + 44, footY - 1, 34, 12) && cur.lastPage < cur.pages.size() - 1) {
                    cur.lastPage++;
                    readerScroll = 0;
                    BetterDrehmalClient.syncBookUpdate(cur);
                    return true;
                }
            }
            if (inRect(mx, my, rightX + rightW - 56, footY - 1, 50, 12)) {
                cur.readState = "READ".equals(cur.readState) ? "READING" : "READ";
                BetterDrehmalClient.syncBookUpdate(cur);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        int delta = (int) (-amount * 16);
        if (activeTab == 1) {
            advScrollY = Math.max(0, advScrollY + delta);
            return true;
        } else if (activeTab == 2) {
            if (mouseX < winX + 130) {
                listScroll = Math.max(0, listScroll + delta);
            } else {
                readerScroll = Math.max(0, readerScroll + delta);
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    private boolean inRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx <= rx + rw && my >= ry && my <= ry + rh;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
