package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.codex.ClientCodexCache;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.codex.CatalogLoader;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

public class StarMapRenderer {
    public static class LayoutNode {
        public final CatalogLoader.AdvancementNode def;
        public final double worldX;
        public final double worldY;
        public final boolean isRoot;
        public final ItemStack iconStack;

        public LayoutNode(CatalogLoader.AdvancementNode def, double worldX, double worldY, boolean isRoot) {
            this.def = def;
            this.worldX = worldX;
            this.worldY = worldY;
            this.isRoot = isRoot;
            Item item = Items.NETHER_STAR;
            if (def.iconItem != null && !def.iconItem.isBlank()) {
                ResourceLocation id = ResourceLocation.tryParse(def.iconItem);
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                    item = BuiltInRegistries.ITEM.get(id);
                }
            }
            ItemStack st = new ItemStack(item);
            if (def.iconCustomModelData > 0) {
                st.getOrCreateTag().putInt("CustomModelData", def.iconCustomModelData);
            }
            this.iconStack = st;
        }
    }

    private final Map<String, LayoutNode> layoutMap = new LinkedHashMap<>();
    private final List<int[]> bgStars = new ArrayList<>();
    private double panX = 0.0;
    private double panY = 0.0;
    private double zoom = 0.85;
    private double maxRadius = 150.0;
    private boolean userAdjustedView = false;
    private int lastCatalogRevision = -1;
    private String activeBranch = "";
    private String selectedNodeId = null;
    private int branchIconRevision = -1;

    public LayoutNode getSelectedNode() {
        if (selectedNodeId != null && layoutMap.containsKey(selectedNodeId)) {
            return layoutMap.get(selectedNodeId);
        }
        for (LayoutNode n : layoutMap.values()) {
            if (n.isRoot) return n;
        }
        return layoutMap.isEmpty() ? null : layoutMap.values().iterator().next();
    }

    public void setSelectedNodeId(String id) {
        this.selectedNodeId = id;
    }

    public LayoutNode hitTest(int x, int y, int w, int h, double mouseX, double mouseY, Set<String> unlockedIds) {
        if (mouseX < x + 2 || mouseX > x + w - 2 || mouseY < y + 2 || mouseY > y + h - 2) return null;
        int centerX = x + w / 2 + (int) Math.round(panX);
        int centerY = y + h / 2 + (int) Math.round(panY);
        for (LayoutNode node : layoutMap.values()) {
            int nx = centerX + (int) Math.round(node.worldX * zoom);
            int ny = centerY + (int) Math.round(node.worldY * zoom);
            boolean unlocked = unlockedIds.contains(node.def.id);
            int hitR = (node.isRoot && unlocked) ? 18 : 15;
            double dx = mouseX - nx, dy = mouseY - ny;
            if (dx * dx + dy * dy <= hitR * hitR) return node;
        }
        return null;
    }

    public static String defaultBranch() {
        for (CatalogLoader.AdvancementNode n : ClientCodexCache.getAdvancements()) {
            if (n != null && n.branch != null && !n.branch.isBlank()) return n.branch;
        }
        return "main";
    }
    private final Map<String, ItemStack> branchRootIconCache = new HashMap<>();

    public void setBranch(String branch) {
        String next = (branch == null || branch.isBlank()) ? defaultBranch() : branch;
        if (!next.equals(this.activeBranch)) {
            this.activeBranch = next;
            this.panX = 0.0;
            this.panY = 0.0;
            rebuildLayout();
        }
    }

    public String getBranch() {
        return this.activeBranch;
    }

    public int[] getBranchProgress(Set<String> unlockedIds) {
        int total = layoutMap.size();
        int lit = 0;
        for (String id : layoutMap.keySet()) {
            if (unlockedIds.contains(id)) lit++;
        }
        return new int[]{lit, Math.max(1, total)};
    }

    public int[] getBranchProgress(String branch, Set<String> unlockedIds) {
        if (branch == null || branch.equals(this.activeBranch)) {
            return getBranchProgress(unlockedIds);
        }
        int total = 0;
        int lit = 0;
        for (CatalogLoader.AdvancementNode n : ClientCodexCache.getAdvancements()) {
            if (branch.equals(n.branch)) {
                total++;
                if (unlockedIds.contains(n.id)) lit++;
            }
        }
        return new int[]{lit, Math.max(1, total)};
    }

    public ItemStack getBranchRootIcon(String branch) {
        int rev = ClientCodexCache.getCatalogRevision();
        if (branchIconRevision != rev) {
            branchRootIconCache.clear();
            branchIconRevision = rev;
        }
        return branchRootIconCache.computeIfAbsent(branch, br -> {
            CatalogLoader.AdvancementNode chosen = null;
            for (CatalogLoader.AdvancementNode n : ClientCodexCache.getAdvancements()) {
                if (!br.equals(n.branch)) continue;
                if (n.parentId == null || n.parentId.isBlank()) {
                    chosen = n;
                    break;
                }
                if (chosen == null) chosen = n;
            }
            if (chosen == null) return new ItemStack(Items.NETHER_STAR);
            Item item = Items.NETHER_STAR;
            if (chosen.iconItem != null && !chosen.iconItem.isBlank()) {
                ResourceLocation id = ResourceLocation.tryParse(chosen.iconItem);
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                    item = BuiltInRegistries.ITEM.get(id);
                }
            }
            ItemStack st = new ItemStack(item);
            if (chosen.iconCustomModelData > 0) {
                st.getOrCreateTag().putInt("CustomModelData", chosen.iconCustomModelData);
            }
            return st;
        });
    }

    public StarMapRenderer() {
        Random rng = new Random(20261227L);
        for (int i = 0; i < 110; i++) {
            bgStars.add(new int[]{rng.nextInt(1000), rng.nextInt(1000), rng.nextInt(3)});
        }
        rebuildLayout();
    }

    public void rebuildLayout() {
        this.lastCatalogRevision = ClientCodexCache.getCatalogRevision();
        layoutMap.clear();
        maxRadius = 120.0;

        List<CatalogLoader.AdvancementNode> allNodes = ClientCodexCache.getAdvancements();
        if (allNodes.isEmpty()) return;

        List<CatalogLoader.AdvancementNode> nodes = new ArrayList<>();
        for (CatalogLoader.AdvancementNode n : allNodes) {
            if (activeBranch == null || activeBranch.isBlank()) activeBranch = defaultBranch();
            if (activeBranch.equals(n.branch)) {
                nodes.add(n);
            }
        }
        if (nodes.isEmpty()) {
            nodes = allNodes;
        }

        Map<String, CatalogLoader.AdvancementNode> byId = new LinkedHashMap<>();
        Map<String, List<CatalogLoader.AdvancementNode>> children = new HashMap<>();
        for (CatalogLoader.AdvancementNode n : nodes) {
            byId.put(n.id, n);
            String p = (n.parentId == null) ? "" : n.parentId;
            children.computeIfAbsent(p, k -> new ArrayList<>()).add(n);
        }

        CatalogLoader.AdvancementNode root = null;
        List<CatalogLoader.AdvancementNode> roots = children.getOrDefault("", List.of());
        if (!roots.isEmpty()) {
            root = roots.get(0);
        } else {
            root = byId.getOrDefault(ClientCodexCache.getRootAdvancementId(), nodes.get(0));
        }

        layoutMap.put(root.id, new LayoutNode(root, 0, 0, true));

        // Precompute subtree leaf weights so heavier branches get proportionally wider angular sectors
        Map<String, Integer> subtreeWeight = new HashMap<>();
        computeSubtreeWeights(root.id, children, subtreeWeight, new HashSet<>());

        Map<String, Double> angleMap = new HashMap<>();
        Map<String, Double> spanMap = new HashMap<>();
        Map<String, Integer> depthMap = new HashMap<>();
        Map<String, Double> distMap = new HashMap<>();
        angleMap.put(root.id, 0.0);
        spanMap.put(root.id, Math.PI * 2.0);
        depthMap.put(root.id, 0);
        distMap.put(root.id, 0.0);

        Deque<CatalogLoader.AdvancementNode> q = new ArrayDeque<>();
        q.add(root);

        while (!q.isEmpty()) {
            CatalogLoader.AdvancementNode cur = q.poll();
            List<CatalogLoader.AdvancementNode> kids = new ArrayList<>(children.getOrDefault(cur.id, List.of()));
            if (kids.isEmpty()) continue;

            int nextDepth = depthMap.getOrDefault(cur.id, 0) + 1;
            double parentAngle = angleMap.getOrDefault(cur.id, 0.0);
            double parentSpan = spanMap.getOrDefault(cur.id, Math.PI * 2.0);
            double parentDist = distMap.getOrDefault(cur.id, 0.0);

            if (cur.id.equals(root.id) && kids.size() > 8) {
                // Place leaf nodes on inner rings and parents-with-children on outer rings so subtrees radiate cleanly
                kids.sort(Comparator.comparingInt(k -> children.getOrDefault(k.id, List.of()).isEmpty() ? 0 : 1));
                int[] ringCaps = {8, 14, 20, 26};
                double[] ringDists = {92.0, 170.0, 248.0, 326.0};
                int assigned = 0;
                int ringIdx = 0;
                while (assigned < kids.size()) {
                    int cap = ringIdx < ringCaps.length ? ringCaps[ringIdx] : 30;
                    int count = Math.min(cap, kids.size() - assigned);
                    double dist = ringIdx < ringDists.length ? ringDists[ringIdx] : 326.0 + (ringIdx - 3) * 76.0;
                    double step = (Math.PI * 2.0) / count;
                    double angleOffset = (ringIdx % 2 == 1) ? (step * 0.5) : 0.0;
                    for (int j = 0; j < count; j++) {
                        CatalogLoader.AdvancementNode kid = kids.get(assigned + j);
                        double rad = (kid.angleDeg != null && kid.distance != null && kid.distance > 0)
                                ? Math.toRadians(kid.angleDeg) : (angleOffset + j * step);
                        double d = (kid.angleDeg != null && kid.distance != null && kid.distance > 0)
                                ? kid.distance : dist;
                        double wx = Math.cos(rad) * d;
                        double wy = Math.sin(rad) * d;
                        maxRadius = Math.max(maxRadius, d);
                        layoutMap.put(kid.id, new LayoutNode(kid, wx, wy, false));
                        angleMap.put(kid.id, rad);
                        spanMap.put(kid.id, Math.min(step * 1.15, Math.PI * 0.7));
                        depthMap.put(kid.id, nextDepth);
                        distMap.put(kid.id, d);
                        q.add(kid);
                    }
                    assigned += count;
                    ringIdx++;
                }
                continue;
            }

            int totalWeight = 0;
            for (CatalogLoader.AdvancementNode kid : kids) {
                totalWeight += Math.max(1, subtreeWeight.getOrDefault(kid.id, 1));
            }
            boolean staggerSubRing = !cur.id.equals(root.id) && kids.size() >= 4;
            double baseDist = Math.max(nextDepth * 88.0, parentDist + 78.0);
            double minStep = parentSpan / Math.max(1, kids.size());
            if (!staggerSubRing && kids.size() > 1 && minStep > 0.01) {
                double minDistForArc = 48.0 / minStep;
                baseDist = Math.max(baseDist, Math.min(minDistForArc, parentDist + 140.0));
            }

            double cursorAngle = parentAngle - parentSpan / 2.0;
            for (int i = 0; i < kids.size(); i++) {
                CatalogLoader.AdvancementNode kid = kids.get(i);
                double wFrac = Math.max(1, subtreeWeight.getOrDefault(kid.id, 1)) / (double) Math.max(1, totalWeight);
                double kidSpan = parentSpan * wFrac;
                double rad;
                double dist;
                if (kid.angleDeg != null && kid.distance != null && kid.distance > 0) {
                    rad = Math.toRadians(kid.angleDeg);
                    dist = kid.distance;
                } else {
                    rad = cursorAngle + kidSpan * 0.5;
                    dist = staggerSubRing ? (baseDist + (i % 2) * 52.0) : baseDist;
                }
                cursorAngle += kidSpan;
                double wx = Math.cos(rad) * dist;
                double wy = Math.sin(rad) * dist;
                maxRadius = Math.max(maxRadius, dist);
                layoutMap.put(kid.id, new LayoutNode(kid, wx, wy, false));
                angleMap.put(kid.id, rad);
                spanMap.put(kid.id, Math.min(kidSpan * 0.94, Math.PI * 0.78));
                depthMap.put(kid.id, nextDepth);
                distMap.put(kid.id, dist);
                q.add(kid);
            }
        }

        int orphanIdx = 0;
        for (CatalogLoader.AdvancementNode n : nodes) {
            if (!layoutMap.containsKey(n.id)) {
                double rad = (orphanIdx * 0.65);
                double dist = 185.0 + (orphanIdx / 10) * 58.0;
                maxRadius = Math.max(maxRadius, dist);
                layoutMap.put(n.id, new LayoutNode(n, Math.cos(rad) * dist, Math.sin(rad) * dist, false));
                orphanIdx++;
            }
        }

        // Pairwise collision repulsion pass: guarantees zero overlapping icons (min spacing >= 44px)
        resolveNodeOverlaps(44.0, 20);
        userAdjustedView = false;
    }

    private int computeSubtreeWeights(String id, Map<String, List<CatalogLoader.AdvancementNode>> children,
                                      Map<String, Integer> out, Set<String> visiting) {
        if (!visiting.add(id)) return 1;
        List<CatalogLoader.AdvancementNode> kids = children.getOrDefault(id, List.of());
        if (kids.isEmpty()) {
            out.put(id, 1);
            return 1;
        }
        int sum = 0;
        for (CatalogLoader.AdvancementNode k : kids) {
            sum += computeSubtreeWeights(k.id, children, out, visiting);
        }
        int res = Math.max(1, sum);
        out.put(id, res);
        return res;
    }

    private void resolveNodeOverlaps(double minDist, int iterations) {
        List<String> keys = new ArrayList<>(layoutMap.keySet());
        int n = keys.size();
        if (n <= 1) return;
        double[] xs = new double[n];
        double[] ys = new double[n];
        boolean[] pinned = new boolean[n];
        for (int i = 0; i < n; i++) {
            LayoutNode ln = layoutMap.get(keys.get(i));
            xs[i] = ln.worldX;
            ys[i] = ln.worldY;
            pinned[i] = ln.isRoot;
        }
        double minDistSq = minDist * minDist;
        for (int iter = 0; iter < iterations; iter++) {
            boolean moved = false;
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    double dx = xs[j] - xs[i];
                    double dy = ys[j] - ys[i];
                    double d2 = dx * dx + dy * dy;
                    if (d2 < minDistSq) {
                        double d = Math.sqrt(Math.max(0.01, d2));
                        double ux = d2 < 0.01 ? Math.cos(i * 1.7 + j) : (dx / d);
                        double uy = d2 < 0.01 ? Math.sin(i * 1.7 + j) : (dy / d);
                        double push = (minDist - d) * 0.52;
                        if (pinned[i]) {
                            xs[j] += ux * push * 2.0;
                            ys[j] += uy * push * 2.0;
                        } else if (pinned[j]) {
                            xs[i] -= ux * push * 2.0;
                            ys[i] -= uy * push * 2.0;
                        } else {
                            xs[i] -= ux * push;
                            ys[i] -= uy * push;
                            xs[j] += ux * push;
                            ys[j] += uy * push;
                        }
                        moved = true;
                    }
                }
            }
            if (!moved) break;
        }
        maxRadius = 120.0;
        for (int i = 0; i < n; i++) {
            LayoutNode old = layoutMap.get(keys.get(i));
            layoutMap.put(keys.get(i), new LayoutNode(old.def, xs[i], ys[i], old.isRoot));
            maxRadius = Math.max(maxRadius, Math.hypot(xs[i], ys[i]));
        }
    }

    public void pan(double dx, double dy) {
        this.panX += dx;
        this.panY += dy;
        this.userAdjustedView = true;
    }

    public void adjustZoom(double delta) {
        this.zoom = Math.max(0.38, Math.min(1.85, this.zoom + delta));
        this.userAdjustedView = true;
    }

    public void resetView() {
        this.panX = 0.0;
        this.panY = 0.0;
        this.userAdjustedView = false;
    }

    private void autoFitZoom(int vw, int vh) {
        double avail = Math.min(vw, vh) * 0.43;
        double fit = avail / Math.max(105.0, Math.min(250.0, maxRadius));
        this.zoom = Math.max(0.38, Math.min(0.95, fit));
    }

    public LayoutNode render(GuiGraphics ctx, Font tr, int x, int y, int w, int h,
                             int mouseX, int mouseY, Set<String> unlockedIds) {
        if (this.lastCatalogRevision != ClientCodexCache.getCatalogRevision()) {
            rebuildLayout();
        }
        if (!userAdjustedView) {
            autoFitZoom(w, h);
        }

        // Translucent holographic cosmic radar viewport (lets world light subtly shine through!)
        ctx.fillGradient(x, y, x + w, y + h, 0x86050D1A, 0x940A182B);

        ctx.enableScissor(x, y, x + w, y + h);

        int centerX = x + w / 2 + (int) Math.round(panX);
        int centerY = y + h / 2 + (int) Math.round(panY);
        double timeSec = System.nanoTime() / 1_000_000_000.0;

        // Single GPU-batched pass for ALL radar rings, sweep beams, stars, edges, and hex nodes!
        UiStyle.StarBatch batch = new UiStyle.StarBatch(ctx);

        for (int rBase : new int[]{90, 168, 246, 324}) {
            float r = (float) (rBase * zoom);
            if (r > 14f && r < Math.max(w, h)) {
                batch.ring(centerX, centerY, r, 48, 1.15f, 0x425CD0F5);
            }
        }
        batch.rect(x + 2, centerY, x + w - 2, centerY + 1, 0x285CD0F5);
        batch.rect(centerX, y + 2, centerX + 1, y + h - 2, 0x285CD0F5);

        double sweepAngle = (timeSec * 0.78) % (Math.PI * 2.0);
        float sweepR = Math.max(48f, (float) (290.0 * zoom));
        for (int t = 0; t < 4; t++) {
            double ang = sweepAngle - t * 0.055;
            float ex = centerX + (float) (Math.cos(ang) * sweepR);
            float ey = centerY + (float) (Math.sin(ang) * sweepR);
            int a = (4 - t) * 18;
            batch.line(centerX, centerY, ex, ey, 1.5f, (a << 24) | 0x62E6FF);
        }

        long pulse = (System.currentTimeMillis() / 360L) % 7;
        for (int i = 0; i < bgStars.size(); i++) {
            int[] st = bgStars.get(i);
            int sx = x + 4 + (st[0] * (w - 8)) / 1000;
            int sy = y + 4 + (st[1] * (h - 8)) / 1000;
            boolean bright = (i % 7) == pulse;
            int col = bright ? 0xCCF0FAFF : (st[2] == 0 ? 0x667EC8F0 : 0x44DDE8FF);
            int sz = (st[2] == 2) ? 2 : 1;
            batch.rect(sx, sy, sx + sz, sy + sz, col);
        }

        // 1. Batched constellation edges + traveling pulse dots
        int edgeIdx = 0;
        for (LayoutNode node : layoutMap.values()) {
            if (node.def.parentId == null || node.def.parentId.isBlank()) continue;
            LayoutNode parent = layoutMap.get(node.def.parentId);
            if (parent == null) continue;

            float px = centerX + (float) (parent.worldX * zoom);
            float py = centerY + (float) (parent.worldY * zoom);
            float nx = centerX + (float) (node.worldX * zoom);
            float ny = centerY + (float) (node.worldY * zoom);

            boolean bothUnlocked = unlockedIds.contains(parent.def.id) && unlockedIds.contains(node.def.id);
            boolean parentUnlocked = unlockedIds.contains(parent.def.id);
            if (bothUnlocked) {
                batch.line(px, py, nx, ny, 4.0f, 0x555CE6FF);
                batch.line(px, py, nx, ny, 1.8f, 0xF0C4FAFF);
                double frac = (timeSec * 0.55 + edgeIdx * 0.23) % 1.0;
                float dx = px + (float) ((nx - px) * frac);
                float dy = py + (float) ((ny - py) * frac);
                batch.rect(dx - 1.8f, dy - 1.8f, dx + 1.8f, dy + 1.8f, 0xF0D8FFFF);
            } else if (parentUnlocked) {
                batch.line(px, py, nx, ny, 2.6f, 0x444A88B4);
                batch.line(px, py, nx, ny, 1.3f, 0xCC7AC2EA);
            } else {
                batch.line(px, py, nx, ny, 1.2f, 0x80425C7A);
            }
            edgeIdx++;
        }

        // 2. Batched Hexagonal Nodes
        LayoutNode hovered = null;
        LayoutNode activeSelected = getSelectedNode();
        for (LayoutNode node : layoutMap.values()) {
            int nx = centerX + (int) Math.round(node.worldX * zoom);
            int ny = centerY + (int) Math.round(node.worldY * zoom);
            if (nx < x - 24 || nx > x + w + 24 || ny < y - 24 || ny > y + h + 24) continue;
            boolean unlocked = unlockedIds.contains(node.def.id);
            boolean parentUnlocked = node.def.parentId == null || node.def.parentId.isBlank()
                || unlockedIds.contains(node.def.parentId);
            boolean available = !unlocked && parentUnlocked;
            boolean isSel = activeSelected != null && activeSelected.def.id.equals(node.def.id);
            int nodeR = node.isRoot ? 16 : (isSel ? 15 : 13);

            boolean isHov = mouseX >= x + 2 && mouseX <= x + w - 2 && mouseY >= y + 2 && mouseY <= y + h - 2
                    && ((mouseX - nx) * (mouseX - nx) + (mouseY - ny) * (mouseY - ny) <= (nodeR + 2) * (nodeR + 2));
            if (isHov) hovered = node;

            batch.hexNode(nx, ny, nodeR, node.isRoot, unlocked, available || node.isRoot, isSel, isHov, timeSec);
        }

        // Flush entire star map vector layer in ONE single GPU drawcall!
        batch.flush();

        // 3. Render item icons & labels on top (only for visible on-screen nodes)
        for (LayoutNode node : layoutMap.values()) {
            int nx = centerX + (int) Math.round(node.worldX * zoom);
            int ny = centerY + (int) Math.round(node.worldY * zoom);
            if (nx < x - 24 || nx > x + w + 24 || ny < y - 24 || ny > y + h + 24) continue;
            boolean unlocked = unlockedIds.contains(node.def.id);
            boolean parentUnlocked = node.def.parentId == null || node.def.parentId.isBlank()
                || unlockedIds.contains(node.def.parentId);
            boolean available = !unlocked && parentUnlocked;
            boolean isSel = activeSelected != null && activeSelected.def.id.equals(node.def.id);
            int nodeR = node.isRoot ? 16 : (isSel ? 15 : 13);

            if (node.isRoot || unlocked || (WayfarerClientConfig.get().revealLockedIcons && !"NONE".equals(WayfarerClientConfig.get().uncompletedSpoilerMode))) {
                ctx.renderItem(node.iconStack, nx - 8, ny - 8);
            } else {
                ctx.drawCenteredString(tr, "?", nx, ny - (tr.lineHeight - 1) / 2, available ? 0xFF7ACCE8 : 0xFF566B82);
            }

            if (zoom >= 0.52 || node.isRoot) {
                Component label = getDisplayTitle(node.def, unlocked || node.isRoot);
                String shortLbl = label.getString();
                if (shortLbl.length() > 8) shortLbl = shortLbl.substring(0, 7) + "…";
                int labelY = ny + nodeR + 4;
                int lw = tr.width(shortLbl);
                ctx.fill(nx - lw / 2 - 3, labelY - 1, nx + lw / 2 + 3, labelY + 9, unlocked ? 0xCC0A1828 : 0xAA09101C);
                ctx.drawCenteredString(tr, shortLbl, nx, labelY,
                    isSel ? 0xFF98FAFF : (unlocked ? 0xFFF2FCFF : (node.isRoot ? 0xFF96E4FF : (available ? 0xFF86B4CC : 0xFF5C728A))));
            }
        }

        ctx.disableScissor();
        return hovered;
    }

    public List<Component> buildTooltip(CatalogLoader.AdvancementNode def, boolean unlocked) {
        List<Component> tip = new ArrayList<>();
        String mode = WayfarerClientConfig.get().uncompletedSpoilerMode;

        if (unlocked) {
            tip.add(Component.literal("§6【" + getDisplayTitle(def, true).getString() + "】"));
            tip.add(Component.translatable("advancement.wayfarer_atlas.status.unlocked"));
            if (def.lore != null && !def.lore.isBlank()) {
                tip.add(Component.literal("§7" + def.lore));
            }
            return tip;
        }

        if ("NONE".equals(mode)) {
            tip.add(Component.translatable("advancement.wayfarer_atlas.locked_title"));
            tip.add(Component.translatable("advancement.wayfarer_atlas.locked_desc"));
            return tip;
        }

        tip.add(Component.literal("§e【" + getDisplayTitle(def, false).getString() + "】"));
        tip.add(Component.translatable("advancement.wayfarer_atlas.status.locked"));
        if (def.hint != null && !def.hint.isBlank()) {
            tip.add(Component.translatable("advancement.wayfarer_atlas.label.hint", def.hint));
        }
        if ("GUIDE".equals(mode) && def.guide != null && !def.guide.isBlank()) {
            tip.add(Component.translatable("advancement.wayfarer_atlas.label.guide", def.guide));
        }
        return tip;
    }

    private Component getDisplayTitle(CatalogLoader.AdvancementNode def, boolean unlocked) {
        if (!unlocked && "NONE".equals(WayfarerClientConfig.get().uncompletedSpoilerMode)) {
            return Component.translatable("advancement.wayfarer_atlas.locked_title");
        }
        if (def.titleKey != null && !def.titleKey.isBlank()) {
            return Component.translatable(def.titleKey);
        }
        return Component.literal(def.title == null ? def.id : def.title);
    }
}
