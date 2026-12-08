package cc.sighs.informationera.client;

import cc.sighs.informationera.net.GeneratorPanelState;
import cc.sighs.informationera.net.GeneratorTerrainState;
import cc.sighs.informationera.server.disk.GeneratorChunkPlan;
import com.sighs.apricityui.canvas.CanvasRenderingContext2D;
import com.sighs.apricityui.element.Canvas;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import com.sighs.apricityui.ui.Tooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.awt.image.BufferedImage;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 储存发生器管理面板的文档控制器。
 *
 * <p>外层是一个真实的 {@link GeneratorPanelScreen}；本类只负责该 Screen 持有的 AUI 文档：
 * 呈现服务端下发的权威状态，地图点击只提交“期望区块”请求，连通性、半径、总额、revision
 * 与运行态全部由服务端重新计算。平移/缩放/点击均使用 AUI 文档内事件，不调用任何系统鼠标
 * 或窗口输入。
 */
final class GeneratorPanelWindowController {

    private static final double MAX_WIDTH = 980.0;
    private static final double MAX_HEIGHT = 720.0;
    private static final double MIN_MARGIN = 12.0;
    private static final double CELL_BASE = 22.0;
    private static final double ZOOM_MIN = 0.55;
    private static final double ZOOM_MAX = 2.4;
    private static final double ZOOM_STEP = 0.2;

    private static Document document;
    private static GeneratorPanelScreen screen;
    private static Element window;
    private static Element viewport;
    private static Element map;
    private static Canvas mapCanvas;
    private static Element hover;
    private static Element status;
    private static Element statusDot;
    private static Element networkBadge;
    private static Element forced;
    private static Element mapCount;
    private static Element hint;
    private static GeneratorPanelState state;
    private static GeneratorTerrainState terrain;
    private static BufferedImage terrainImage;
    private static BlockPos pendingPos;
    private static String notice = "";
    private static String noticeKind = "";
    private static boolean loading;
    private static boolean saving;
    private static int languageVersion = -1;

    private static double viewportWidth;
    private static double viewportHeight;
    private static double windowX;
    private static double windowY;
    private static double windowWidth;
    private static double windowHeight;
    private static boolean draggingWindow;
    private static double dragStartX;
    private static double dragStartY;
    private static double dragWindowX;
    private static double dragWindowY;

    private static double zoom = 1.0;
    private static double panX;
    private static double panY;
    private static double lastCellSize;
    private static boolean mapCentered;
    private static String mapKey = "";
    private static boolean draggingMap;
    private static boolean mapMoved;
    private static boolean suppressMapClick;
    private static double mapStartX;
    private static double mapStartY;
    private static double mapStartPanX;
    private static double mapStartPanY;
    private static double lastViewportWidth = -1;
    private static double lastViewportHeight = -1;

    private GeneratorPanelWindowController() {
    }

    static void attach(GeneratorPanelScreen owner, Document attached) {
        if (owner == null || attached == null) {
            return;
        }
        if (document == attached) {
            onResize();
            return;
        }
        detach();
        screen = owner;
        document = attached;
        pendingPos = owner.pos();
        GeneratorOverlayGate.suspend(attached);
        ExplorerTheme.apply(document);
        window = document.getElementById("sg-window");
        viewport = document.getElementById("sg-map-viewport");
        map = document.getElementById("sg-map");
        mapCanvas = document.getElementById("sg-canvas") instanceof Canvas canvas ? canvas : null;
        hover = document.getElementById("sg-hover");
        status = document.getElementById("sg-status");
        statusDot = document.getElementById("sg-status-dot");
        networkBadge = document.getElementById("sg-network");
        forced = document.getElementById("sg-forced");
        mapCount = document.getElementById("sg-map-count");
        hint = document.getElementById("sg-hint");
        state = null;
        terrain = null;
        terrainImage = null;
        notice = "";
        noticeKind = "";
        loading = true;
        saving = false;
        zoom = 1.0;
        mapCentered = false;
        mapKey = "";
        languageVersion = ExplorerKeywordIndex.languageVersion();
        initGeometry();
        bind();
        localize();
        render();
    }

    static void detach() {
        if (document == null) {
            GeneratorOverlayGate.restore();
            screen = null;
            return;
        }
        Tooltip.hide(document);
        // 文档由 GeneratorPanelScreen 创建并在 Screen.removed() 里销毁，这里只断开引用。
        GeneratorOverlayGate.restore();
        document = null;
        screen = null;
        window = null;
        viewport = null;
        map = null;
        mapCanvas = null;
        hover = null;
        status = null;
        statusDot = null;
        networkBadge = null;
        forced = null;
        mapCount = null;
        hint = null;
        state = null;
        terrain = null;
        terrainImage = null;
        pendingPos = null;
        notice = "";
        noticeKind = "";
        loading = false;
        saving = false;
        draggingWindow = false;
        draggingMap = false;
        mapMoved = false;
        suppressMapClick = false;
        lastViewportWidth = -1;
        lastViewportHeight = -1;
    }

    static boolean isOpen() {
        return document != null && screen != null
                && Minecraft.getInstance().screen == screen && !document.isDisposed();
    }

    static GeneratorPanelScreen screen() {
        return screen;
    }

    static BlockPos pendingPos() {
        return pendingPos;
    }

    /** Screen 尺寸变化（GUI 缩放、窗口大小）后重新贴合窗口与地图。 */
    static void onResize() {
        if (document == null) {
            return;
        }
        fitToViewport();
        renderMap(false);
    }

    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    static void onLoading() {
        if (document == null) {
            return;
        }
        loading = true;
        saving = false;
        notice = "";
        noticeKind = "";
        render();
    }

    static void onSaving() {
        if (document == null) {
            return;
        }
        saving = true;
        notice = "";
        noticeKind = "";
        render();
    }

    static void onState(GeneratorPanelState next, boolean wasSaving, boolean ok, String messageKey) {
        if (document == null) {
            return;
        }
        loading = false;
        saving = false;
        state = next;
        if (next.terrain() != null) {
            terrain = next.terrain();
            terrainImage = null;
        }
        if (messageKey != null && !messageKey.isEmpty()) {
            notice = t(messageKey);
            noticeKind = ok ? "ok" : "error";
        } else if (wasSaving && ok) {
            notice = t("informationera.generator.msg.saved");
            noticeKind = "ok";
        } else {
            notice = "";
            noticeKind = "";
        }
        render();
    }

    static void onError(String messageKey) {
        if (document == null) {
            return;
        }
        loading = false;
        saving = false;
        state = null;
        notice = messageKey == null || messageKey.isEmpty()
                ? t("informationera.generator.msg.denied") : t(messageKey);
        noticeKind = "error";
        render();
    }

    static void tick() {
        if (!isOpen()) {
            return;
        }
        // 运行期新建的常驻 Overlay（例如首次 tick 才创建的任务栏）也要一起挂起。
        GeneratorOverlayGate.suspend(document);
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            localize();
            render();
        }
        var view = document.getViewportSize();
        if (view.width() != viewportWidth || view.height() != viewportHeight) {
            fitToViewport();
        }
        if (viewport != null) {
            double vw = viewport.getClientWidth();
            double vh = viewport.getClientHeight();
            if (vw > 0 && vh > 0 && (vw != lastViewportWidth || vh != lastViewportHeight)) {
                boolean firstViewport = lastViewportWidth < 0 || lastViewportHeight < 0;
                lastViewportWidth = vw;
                lastViewportHeight = vh;
                if (!mapCentered || firstViewport) {
                    renderMap(true);
                } else {
                    applyPan();
                }
            }
        }
    }

    // ------------------------------------------------------------ 几何

    private static void initGeometry() {
        var view = document.getViewportSize();
        viewportWidth = view.width();
        viewportHeight = view.height();
        windowWidth = Math.max(1, Math.min(MAX_WIDTH, viewportWidth - MIN_MARGIN * 2));
        windowHeight = Math.max(1, Math.min(MAX_HEIGHT, viewportHeight - MIN_MARGIN * 2));
        windowX = Math.max(0, (viewportWidth - windowWidth) / 2);
        windowY = Math.max(0, (viewportHeight - windowHeight) / 2);
        applyGeometry();
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
    }

    private static void fitToViewport() {
        var view = document.getViewportSize();
        viewportWidth = view.width();
        viewportHeight = view.height();
        windowWidth = Math.max(1, Math.min(MAX_WIDTH, viewportWidth - MIN_MARGIN * 2));
        windowHeight = Math.max(1, Math.min(MAX_HEIGHT, viewportHeight - MIN_MARGIN * 2));
        windowX = clamp(windowX, 0, Math.max(0, viewportWidth - windowWidth));
        windowY = clamp(windowY, 0, Math.max(0, viewportHeight - windowHeight));
        applyGeometry();
    }

    private static void applyGeometry() {
        if (window == null) {
            return;
        }
        window.setInlineStyleProperty("left", px(windowX));
        window.setInlineStyleProperty("top", px(windowY));
        window.setInlineStyleProperty("width", px(windowWidth));
        window.setInlineStyleProperty("height", px(windowHeight));
    }

    // ------------------------------------------------------------ 交互

    private static void bind() {
        Element titlebar = document.getElementById("sg-titlebar");
        if (titlebar != null) {
            titlebar.addEventListener("mousedown", e -> {
                if (!(e instanceof MouseEvent me) || me.button != 0) {
                    return;
                }
                Element target = me.target instanceof Element element ? element : null;
                if (target != null && target.closest(".fe-window-btn") != null) {
                    return;
                }
                draggingWindow = true;
                dragStartX = me.clientX;
                dragStartY = me.clientY;
                dragWindowX = windowX;
                dragWindowY = windowY;
            });
        }
        document.addEventListener("mousemove", e -> {
            if (!(e instanceof MouseEvent me)) {
                return;
            }
            if (draggingWindow) {
                windowX = clamp(dragWindowX + me.clientX - dragStartX, 0,
                        Math.max(0, viewportWidth - windowWidth));
                windowY = clamp(dragWindowY + me.clientY - dragStartY, 0,
                        Math.max(0, viewportHeight - windowHeight));
                applyGeometry();
            }
            if (draggingMap) {
                panX = mapStartPanX + me.clientX - mapStartX;
                panY = mapStartPanY + me.clientY - mapStartY;
                if (Math.abs(me.clientX - mapStartX) > 3 || Math.abs(me.clientY - mapStartY) > 3) {
                    mapMoved = true;
                }
                applyPan();
            }
        });
        document.addEventListener("mouseup", e -> {
            if (!(e instanceof MouseEvent)) {
                return;
            }
            draggingWindow = false;
            if (draggingMap) {
                draggingMap = false;
                if (mapMoved) {
                    suppressMapClick = true;
                }
                if (viewport != null) {
                    viewport.getClassList().remove("is-dragging");
                }
            }
        });

        bindClick("sg-window-close", GeneratorPanelClient::close);
        bindClick("sg-footer-close", GeneratorPanelClient::close);
        bindClick("sg-guide", GeneratorPanelWindowController::openGuide);
        bindClick("sg-refresh", GeneratorPanelClient::requestRefresh);
        bindClick("sg-zoom-in", () -> setZoom(zoom + ZOOM_STEP));
        bindClick("sg-zoom-out", () -> setZoom(zoom - ZOOM_STEP));
        bindClick("sg-zoom-reset", () -> setZoom(1.0));

        if (viewport != null) {
            viewport.addEventListener("mousedown", e -> {
                if (!(e instanceof MouseEvent me) || me.button != 0) {
                    return;
                }
                mapStartX = me.clientX;
                mapStartY = me.clientY;
                mapStartPanX = panX;
                mapStartPanY = panY;
                mapMoved = false;
                draggingMap = true;
                viewport.getClassList().add("is-dragging");
                Tooltip.hide(document);
            });
            viewport.addEventListener("wheel", e -> {
                if (!(e instanceof MouseEvent me)) {
                    return;
                }
                me.preventDefault();
                zoomAt(me.clientX, me.clientY, me.deltaY < 0 ? ZOOM_STEP : -ZOOM_STEP);
            });
            viewport.addEventListener("mouseover", e -> {
                if (!(e instanceof MouseEvent me)) {
                    return;
                }
                Element cell = cellAt(me);
                if (cell == null) {
                    Tooltip.hide(document);
                    return;
                }
                updateHover(cell);
                Tooltip.show(document, new Position(me.clientX + 14, me.clientY + 18),
                        cellTooltip(cell));
            });
            viewport.addEventListener("mousemove", e -> {
                if (!(e instanceof MouseEvent me)) {
                    return;
                }
                Element cell = cellAt(me);
                if (cell != null) {
                    updateHover(cell);
                    Tooltip.moveActive(new Position(me.clientX + 14, me.clientY + 18));
                } else {
                    Tooltip.hide(document);
                }
            });
            viewport.addEventListener("mouseout", e -> {
                if (e instanceof MouseEvent me && me.target == viewport) {
                    Tooltip.hide(document);
                }
            });
        }
        if (map != null) {
            map.addEventListener("click", e -> {
                Element target = e.target instanceof Element element ? element : null;
                Element cell = target == null ? null : target.closest(".sg-cell");
                if (cell == null) {
                    return;
                }
                if (suppressMapClick) {
                    suppressMapClick = false;
                    return;
                }
                clickCell(cell);
            });
        }
    }

    private static void bindClick(String id, Runnable action) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.addEventListener("click", e -> {
            e.stopPropagation();
            action.run();
        });
    }

    /**
     * 发生器是独立 ApricityScreen，手册不能直接叠在面板上。先明确离开面板，切到物品栏，
     * 再打开桌面手册；保存中禁止离开，避免丢掉正在提交的区块选择。
     */
    private static void openGuide() {
        if (saving) {
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (saving) {
                return;
            }
            GeneratorPanelClient.close();
            GuideWindowController.openTopicFromPanel(GuideTopic.GENERATOR);
        });
    }

    private static void clickCell(Element cell) {
        if (state == null || !state.editable() || saving) {
            notice = t("informationera.generator.msg.not_editable");
            noticeKind = "error";
            renderStatus();
            return;
        }
        int cx = parseInt(cell.getAttribute("data-cx"), 0);
        int cz = parseInt(cell.getAttribute("data-cz"), 0);
        if (cx == state.baseChunkX() && cz == state.baseChunkZ()) {
            notice = t("informationera.generator.msg.base_chunk");
            noticeKind = "warn";
            renderStatus();
            return;
        }
        long key = GeneratorChunkPlan.chunkKey(cx, cz);
        LinkedHashSet<Long> next = new LinkedHashSet<>(state.selection());
        if (!next.remove(key)) {
            if (!hasFaceNeighbor(next, cx, cz)) {
                notice = t("informationera.generator.msg.disconnected");
                noticeKind = "error";
                renderStatus();
                return;
            }
            next.add(key);
        }
        if (next.size() > GeneratorChunkPlan.MAX_EXTRA_CHUNKS) {
            notice = t("informationera.generator.msg.too_many");
            noticeKind = "error";
            renderStatus();
            return;
        }
        notice = "";
        noticeKind = "";
        GeneratorPanelClient.saveChunks(Set.copyOf(next));
    }

    private static boolean hasFaceNeighbor(Set<Long> selection, int cx, int cz) {
        if (state == null) {
            return false;
        }
        if ((Math.abs(cx - state.baseChunkX()) + Math.abs(cz - state.baseChunkZ())) == 1) {
            return true;
        }
        return selection.contains(GeneratorChunkPlan.chunkKey(cx + 1, cz))
                || selection.contains(GeneratorChunkPlan.chunkKey(cx - 1, cz))
                || selection.contains(GeneratorChunkPlan.chunkKey(cx, cz + 1))
                || selection.contains(GeneratorChunkPlan.chunkKey(cx, cz - 1));
    }

    private static Element cellAt(MouseEvent me) {
        Element target = me.target instanceof Element element ? element : null;
        return target == null ? null : target.closest(".sg-cell");
    }

    private static void updateHover(Element cell) {
        if (map == null || cell == null) {
            return;
        }
        for (Element child : map.children) {
            child.getClassList().remove("is-hover");
        }
        cell.getClassList().add("is-hover");
        if (hover != null) {
            hover.setTextContent(cellTooltip(cell));
        }
    }

    // ------------------------------------------------------------ 放大/平移

    private static void setZoom(double value) {
        zoom = clamp(value, ZOOM_MIN, ZOOM_MAX);
        renderMap(false);
        if (mapCentered) {
            centerOnBase();
        }
        applyPan();
        renderZoom();
    }

    private static void zoomAt(double clientX, double clientY, double delta) {
        if (viewport == null) {
            return;
        }
        double oldCell = lastCellSize <= 0 ? CELL_BASE * zoom : lastCellSize;
        double nextZoom = clamp(zoom + delta, ZOOM_MIN, ZOOM_MAX);
        if (nextZoom == zoom) {
            return;
        }
        var rect = viewport.getBoundingClientRect();
        double localX = clientX - rect.left;
        double localY = clientY - rect.top;
        double contentX = (localX - panX) / oldCell;
        double contentY = (localY - panY) / oldCell;
        zoom = nextZoom;
        renderMap(false);
        panX = localX - contentX * lastCellSize;
        panY = localY - contentY * lastCellSize;
        applyPan();
        renderZoom();
    }

    private static void renderMap(boolean resetView) {
        if (document == null || map == null) {
            return;
        }
        Tooltip.hide(document);
        int baseX = state == null
                ? (pendingPos == null ? 0 : pendingPos.getX() >> 4) : state.baseChunkX();
        int baseZ = state == null
                ? (pendingPos == null ? 0 : pendingPos.getZ() >> 4) : state.baseChunkZ();
        String key = baseX + ":" + baseZ;
        if (!key.equals(mapKey)) {
            mapKey = key;
            terrainImage = null;
            resetView = true;
        }
        double cellSize = Math.max(8.0, CELL_BASE * zoom);
        lastCellSize = cellSize;
        if (state != null) {
            clearMapCells();
        }
        map.setInlineStyleProperty("width", px(GeneratorChunkPlan.MAP_SIZE_CHUNKS * cellSize));
        map.setInlineStyleProperty("height", px(GeneratorChunkPlan.MAP_SIZE_CHUNKS * cellSize));
        drawMapCanvas(cellSize, baseX, baseZ);
        if (state == null) {
            // 首帧布局提交前不创建 289 个交互格，避免加载阶段多次 render 叠加旧格。
            if (resetView) {
                centerOnBase();
                mapCentered = true;
            }
            applyPan();
            renderZoom();
            return;
        }
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        Set<Long> selection = state == null ? Set.of() : state.selection();
        boolean editable = state != null && state.editable();
        boolean active = state != null && state.active();
        for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
            for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                int cx = originX + gx;
                int cz = originZ + gz;
                boolean base = cx == baseX && cz == baseZ;
                boolean selected = selection.contains(GeneratorChunkPlan.chunkKey(cx, cz));
                Element cell = document.createElement("div");
                StringBuilder classes = new StringBuilder("sg-cell");
                if (base) {
                    classes.append(" is-base");
                } else if (selected) {
                    classes.append(" is-selected");
                    if (!active) {
                        classes.append(" is-inactive");
                    }
                }
                if (terrain == null || !terrain.hasChunk(cx, cz)) {
                    classes.append(" is-unloaded");
                }
                if (!editable) {
                    classes.append(" is-disabled");
                }
                cell.setAttribute("class", classes.toString());
                cell.setAttribute("data-cx", String.valueOf(cx));
                cell.setAttribute("data-cz", String.valueOf(cz));
                cell.setInlineStyleProperty("left", px(gx * cellSize));
                cell.setInlineStyleProperty("top", px(gz * cellSize));
                cell.setInlineStyleProperty("width", px(cellSize));
                cell.setInlineStyleProperty("height", px(cellSize));
                map.appendChild(cell);
            }
        }
        if (resetView) {
            centerOnBase();
            mapCentered = true;
        }
        applyPan();
        renderZoom();
    }

    private static void clearMapCells() {
        if (map == null) {
            return;
        }
        // 整批清理交互格，避免多次 render 叠加；canvas 地形层单独保留。
        map.clearChildren();
        if (mapCanvas != null) {
            map.appendChild(mapCanvas);
        }
    }

    /**
     * 地形底图只用 AUI canvas 绘制；交互仍由透明 div 格承担。低分辨率地形图由服务端
     * 稀疏样本组成，放大时保持像素块观感，不插值伪造细节。
     */
    private static void drawMapCanvas(double cellSize, int baseX, int baseZ) {
        if (mapCanvas == null) {
            return;
        }
        int size = Math.max(17,
                (int) Math.round(GeneratorChunkPlan.MAP_SIZE_CHUNKS * cellSize));
        if (mapCanvas.getWidth() != size || mapCanvas.getHeight() != size) {
            mapCanvas.setWidth(size);
            mapCanvas.setHeight(size);
        }
        mapCanvas.setInlineStyleProperty("width", px(size));
        mapCanvas.setInlineStyleProperty("height", px(size));
        var ctx = mapCanvas.getContext("2d");
        if (ctx == null) {
            return;
        }
        double drawSize = mapCanvas.getWidth();
        double chunk = drawSize / GeneratorChunkPlan.MAP_SIZE_CHUNKS;
        ctx.clearRect(0, 0, drawSize, drawSize);
        ctx.setFillStyle("#111417");
        ctx.fillRect(0, 0, drawSize, drawSize);

        if (terrainImage == null) {
            terrainImage = buildTerrainImage(baseX, baseZ);
        }
        if (terrainImage != null) {
            ctx.setImageSmoothingEnabled(false);
            ctx.drawImage(terrainImage, 0, 0, drawSize, drawSize);
        }
        drawUnloaded(ctx, chunk, baseX, baseZ);
        drawForced(ctx, chunk, baseX, baseZ);
        drawChunkGrid(ctx, drawSize, chunk);
        drawForcedEdges(ctx, chunk, baseX, baseZ);
        drawBaseMarker(ctx, chunk, baseX, baseZ);
        drawChunkLabels(ctx, chunk, baseX, baseZ);
    }

    private static BufferedImage buildTerrainImage(int baseX, int baseZ) {
        if (terrain == null || terrain.samplesPerChunk() < 1) {
            return null;
        }
        int samples = terrain.samplesPerChunk();
        int pixels = GeneratorChunkPlan.MAP_SIZE_CHUNKS * samples;
        BufferedImage image = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_RGB);
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
            for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                int cx = originX + gx;
                int cz = originZ + gz;
                for (int sz = 0; sz < samples; sz++) {
                    for (int sx = 0; sx < samples; sx++) {
                        int color = terrain.colorAt(cx, cz, sx, sz);
                        image.setRGB(gx * samples + sx, gz * samples + sz,
                                color < 0 ? 0x181B1E : color);
                    }
                }
            }
        }
        return image;
    }

    private static void drawUnloaded(CanvasRenderingContext2D ctx, double chunk,
                                     int baseX, int baseZ) {
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
            for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                int cx = originX + gx;
                int cz = originZ + gz;
                if (terrain != null && terrain.hasChunk(cx, cz)) {
                    continue;
                }
                double x = gx * chunk;
                double y = gz * chunk;
                ctx.setFillStyle("rgba(15,18,21,0.94)");
                ctx.fillRect(x, y, chunk, chunk);
                ctx.save();
                ctx.beginPath();
                ctx.rect(x, y, chunk, chunk);
                ctx.clip();
                ctx.setStrokeStyle("rgba(255,255,255,0.085)");
                ctx.setLineWidth(1.0);
                ctx.beginPath();
                for (double offset = -chunk; offset < chunk * 2.0; offset += 5.0) {
                    ctx.moveTo(x + offset, y);
                    ctx.lineTo(x + offset + chunk, y + chunk);
                }
                ctx.stroke();
                ctx.restore();
            }
        }
    }

    private static void drawForced(CanvasRenderingContext2D ctx, double chunk,
                                   int baseX, int baseZ) {
        Set<Long> forced = forcedChunks(baseX, baseZ);
        boolean active = state == null || state.active();
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
            for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                int cx = originX + gx;
                int cz = originZ + gz;
                if (!forced.contains(GeneratorChunkPlan.chunkKey(cx, cz))) {
                    continue;
                }
                boolean base = cx == baseX && cz == baseZ;
                ctx.setFillStyle(base ? "rgba(96,176,104,0.34)"
                        : active ? "rgba(164,126,255,0.46)" : "rgba(170,64,82,0.48)");
                ctx.fillRect(gx * chunk + 1, gz * chunk + 1, chunk - 2, chunk - 2);
            }
        }
    }

    private static void drawForcedEdges(CanvasRenderingContext2D ctx, double chunk,
                                        int baseX, int baseZ) {
        Set<Long> forced = forcedChunks(baseX, baseZ);
        if (forced.isEmpty()) {
            return;
        }
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        for (int pass = 0; pass < 2; pass++) {
            ctx.setStrokeStyle(pass == 0 ? "rgba(8,10,12,0.78)" : "rgba(255,198,96,0.95)");
            ctx.setLineWidth(pass == 0 ? 3.5 : 1.8);
            ctx.setLineCap("square");
            ctx.beginPath();
            for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
                for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                    int cx = originX + gx;
                    int cz = originZ + gz;
                    if (!forced.contains(GeneratorChunkPlan.chunkKey(cx, cz))) {
                        continue;
                    }
                    double x = gx * chunk;
                    double y = gz * chunk;
                    if (!forced.contains(GeneratorChunkPlan.chunkKey(cx, cz - 1))) {
                        ctx.moveTo(x, y);
                        ctx.lineTo(x + chunk, y);
                    }
                    if (!forced.contains(GeneratorChunkPlan.chunkKey(cx, cz + 1))) {
                        ctx.moveTo(x, y + chunk);
                        ctx.lineTo(x + chunk, y + chunk);
                    }
                    if (!forced.contains(GeneratorChunkPlan.chunkKey(cx - 1, cz))) {
                        ctx.moveTo(x, y);
                        ctx.lineTo(x, y + chunk);
                    }
                    if (!forced.contains(GeneratorChunkPlan.chunkKey(cx + 1, cz))) {
                        ctx.moveTo(x + chunk, y);
                        ctx.lineTo(x + chunk, y + chunk);
                    }
                }
            }
            ctx.stroke();
        }
    }

    private static void drawChunkGrid(CanvasRenderingContext2D ctx, double size, double chunk) {
        ctx.setLineCap("square");
        for (int pass = 0; pass < 2; pass++) {
            ctx.setStrokeStyle(pass == 0 ? "rgba(6,8,10,0.40)" : "rgba(255,255,255,0.16)");
            ctx.setLineWidth(1.0);
            ctx.beginPath();
            for (int i = 0; i <= GeneratorChunkPlan.MAP_SIZE_CHUNKS; i++) {
                double offset = i * chunk + (pass == 0 ? 0.0 : 1.0);
                if (offset >= size) {
                    continue;
                }
                ctx.moveTo(offset, 0);
                ctx.lineTo(offset, size);
                ctx.moveTo(0, offset);
                ctx.lineTo(size, offset);
            }
            ctx.stroke();
        }
    }

    private static void drawBaseMarker(CanvasRenderingContext2D ctx, double chunk,
                                       int baseX, int baseZ) {
        int radius = GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        double x = radius * chunk;
        double y = radius * chunk;
        ctx.setStrokeStyle("rgba(128,224,146,0.95)");
        ctx.setLineWidth(1.5);
        ctx.strokeRect(x + 3, y + 3, chunk - 6, chunk - 6);
        double cx = x + chunk / 2.0;
        double cy = y + chunk / 2.0;
        double r = Math.max(4.5, chunk * 0.26);
        ctx.beginPath();
        ctx.moveTo(cx, cy - r);
        ctx.lineTo(cx + r, cy);
        ctx.lineTo(cx, cy + r);
        ctx.lineTo(cx - r, cy);
        ctx.closePath();
        ctx.setFillStyle("rgba(110,206,126,0.98)");
        ctx.fill();
        ctx.setStrokeStyle("rgba(5,10,7,0.92)");
        ctx.setLineWidth(2.0);
        ctx.stroke();
    }

    private static void drawChunkLabels(CanvasRenderingContext2D ctx, double chunk,
                                        int baseX, int baseZ) {
        if (chunk < 15.0) {
            return;
        }
        boolean detailed = chunk >= 40.0;
        int fontSize = Math.max(8, Math.min(11, (int) Math.round(chunk * 0.30)));
        ctx.setFont(fontSize + "px sans-serif");
        ctx.setTextAlign("left");
        ctx.setTextBaseline("top");
        int originX = baseX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        for (int gx = 0; gx < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gx++) {
            for (int gz = 0; gz < GeneratorChunkPlan.MAP_SIZE_CHUNKS; gz++) {
                int cx = originX + gx;
                int cz = originZ + gz;
                long key = GeneratorChunkPlan.chunkKey(cx, cz);
                boolean base = cx == baseX && cz == baseZ;
                boolean selected = state != null && state.selection().contains(key);
                if (!detailed && !base && !selected) {
                    continue;
                }
                String label = cx + "," + cz;
                double x = gx * chunk + 2.0;
                double y = gz * chunk + 1.0;
                ctx.setFillStyle("rgba(4,6,8,0.68)");
                ctx.fillText(label, x + 1, y + 1);
                ctx.setFillStyle("rgba(255,255,255,0.78)");
                ctx.fillText(label, x, y);
            }
        }
    }

    private static Set<Long> forcedChunks(int baseX, int baseZ) {
        LinkedHashSet<Long> forced = new LinkedHashSet<>();
        forced.add(GeneratorChunkPlan.baseKey(baseX, baseZ));
        if (state != null) {
            forced.addAll(state.selection());
        }
        return forced;
    }

    private static void centerOnBase() {
        if (viewport == null) {
            return;
        }
        double vw = viewport.getClientWidth();
        double vh = viewport.getClientHeight();
        double cellSize = lastCellSize <= 0 ? CELL_BASE * zoom : lastCellSize;
        double baseCenter = (GeneratorChunkPlan.MAP_RADIUS_CHUNKS + 0.5) * cellSize;
        panX = vw / 2 - baseCenter;
        panY = vh / 2 - baseCenter;
    }

    private static void applyPan() {
        if (map == null || viewport == null) {
            return;
        }
        double vw = viewport.getClientWidth();
        double vh = viewport.getClientHeight();
        double cellSize = lastCellSize <= 0 ? CELL_BASE * zoom : lastCellSize;
        double mapSize = GeneratorChunkPlan.MAP_SIZE_CHUNKS * cellSize;
        if (mapSize <= vw) {
            panX = (vw - mapSize) / 2;
        } else {
            panX = clamp(panX, vw - mapSize, 0);
        }
        if (mapSize <= vh) {
            panY = (vh - mapSize) / 2;
        } else {
            panY = clamp(panY, vh - mapSize, 0);
        }
        map.setInlineStyleProperty("left", px(panX));
        map.setInlineStyleProperty("top", px(panY));
    }

    private static void renderZoom() {
        setText("sg-zoom-value", String.valueOf(Math.round(zoom * 100)) + "%");
    }

    // ------------------------------------------------------------ 文案与状态

    private static void localize() {
        setText("sg-title", t("informationera.generator.title"));
        setText("sg-subtitle", t("informationera.generator.subtitle"));
        setText("sg-status-title", t("informationera.generator.section.status"));
        setText("sg-owner-label", t("informationera.generator.owner"));
        setText("sg-anchor-label", t("informationera.generator.anchor"));
        setText("sg-dimension-label", t("informationera.generator.dimension"));
        setText("sg-network-label", t("informationera.generator.network"));
        setText("sg-forced-label", t("informationera.generator.forced"));
        setText("sg-limit-label", t("informationera.generator.limit"));
        setText("sg-legend-title", t("informationera.generator.section.legend"));
        setText("sg-legend-base", t("informationera.generator.legend.base"));
        setText("sg-legend-selected", t("informationera.generator.legend.selected"));
        setText("sg-legend-inactive", t("informationera.generator.legend.inactive"));
        setText("sg-legend-available", t("informationera.generator.legend.available"));
        setText("sg-legend-unloaded", t("informationera.generator.legend.unloaded"));
        setText("sg-map-title", t("informationera.generator.section.map"));
        setText("sg-zoom-reset", t("informationera.generator.zoom.reset"));
        setText("sg-refresh", t("informationera.generator.refresh"));
        setText("sg-guide", t(GuideTopic.GENERATOR.labelKey()));
        setText("sg-footer-close", t("informationera.fe.close"));
        Element close = document.getElementById("sg-window-close");
        if (close != null) {
            close.setAttribute("aria-label", t("informationera.fe.close"));
            close.setAttribute("title", t("informationera.fe.close"));
        }
        Element zoomOut = document.getElementById("sg-zoom-out");
        if (zoomOut != null) {
            zoomOut.setAttribute("title", t("informationera.generator.zoom.out"));
        }
        Element zoomIn = document.getElementById("sg-zoom-in");
        if (zoomIn != null) {
            zoomIn.setAttribute("title", t("informationera.generator.zoom.in"));
        }
    }

    private static void render() {
        if (document == null) {
            return;
        }
        if (state != null) {
            setText("sg-owner", state.ownerName());
            setText("sg-anchor", t(state.anchorKindKey()));
            setText("sg-dimension", state.dimension());
            setText("sg-forced", t("informationera.generator.forced.value",
                    String.valueOf(state.forcedChunks()),
                    String.valueOf(GeneratorChunkPlan.MAX_FORCED_CHUNKS)));
            setText("sg-limit", t("informationera.generator.limit.value",
                    String.valueOf(GeneratorChunkPlan.MAX_EXTRA_CHUNKS),
                    String.valueOf(GeneratorChunkPlan.MAX_FORCED_CHUNKS)));
            setText("sg-map-count", t("informationera.generator.map.count",
                    String.valueOf(state.selection().size()),
                    String.valueOf(GeneratorChunkPlan.MAX_EXTRA_CHUNKS)));
            if (networkBadge != null) {
                networkBadge.setTextContent(t(state.valid()
                        ? "informationera.generator.status.ok" : state.reasonKey()));
                networkBadge.getClassList().remove("badge-success");
                networkBadge.getClassList().remove("badge-danger");
                networkBadge.getClassList().add(state.valid() ? "badge-success" : "badge-danger");
            }
            if (hint != null) {
                hint.setTextContent(t(state.editable()
                        ? "informationera.generator.hint.edit"
                        : "informationera.generator.hint.locked"));
            }
        } else {
            setText("sg-owner", "-");
            setText("sg-anchor", "-");
            setText("sg-dimension", "-");
            setText("sg-forced", "-");
            setText("sg-limit", t("informationera.generator.limit.value",
                    String.valueOf(GeneratorChunkPlan.MAX_EXTRA_CHUNKS),
                    String.valueOf(GeneratorChunkPlan.MAX_FORCED_CHUNKS)));
            setText("sg-map-count", "");
            if (networkBadge != null) {
                networkBadge.setTextContent(loading
                        ? t("informationera.generator.loading")
                        : t("informationera.generator.status.invalid"));
                networkBadge.getClassList().remove("badge-success");
                networkBadge.getClassList().remove("badge-danger");
            }
            if (hint != null) {
                hint.setTextContent(t("informationera.generator.hint.locked"));
            }
        }
        renderMap(state == null);
        renderStatus();
        updateGuideButton();
    }

    private static void updateGuideButton() {
        Element guide = document == null ? null : document.getElementById("sg-guide");
        if (guide == null) {
            return;
        }
        guide.setDisabled(saving);
        guide.setAttribute("aria-disabled", saving ? "true" : "false");
        if (saving) {
            guide.getClassList().add("is-disabled");
        } else {
            guide.getClassList().remove("is-disabled");
        }
    }

    private static void renderStatus() {
        if (document == null) {
            return;
        }
        String text;
        String kind;
        if (saving) {
            text = t("informationera.generator.saving");
            kind = "warn";
        } else if (!notice.isEmpty()) {
            text = notice;
            kind = noticeKind.isEmpty() ? "warn" : noticeKind;
        } else if (loading) {
            text = t("informationera.generator.loading");
            kind = "warn";
        } else if (state != null && state.valid()) {
            text = t("informationera.generator.status.ok");
            kind = "ok";
        } else if (state != null) {
            text = t(state.reasonKey());
            kind = "error";
        } else {
            text = t("informationera.generator.status.invalid");
            kind = "error";
        }
        if (status != null) {
            status.setTextContent(text);
            status.getClassList().remove("is-ok");
            status.getClassList().remove("is-warn");
            status.getClassList().remove("is-error");
            status.getClassList().add("is-" + kind);
        }
        if (statusDot != null) {
            statusDot.getClassList().remove("is-ok");
            statusDot.getClassList().remove("is-warn");
            statusDot.getClassList().remove("is-error");
            statusDot.getClassList().add("is-" + kind);
        }
    }

    private static String cellTooltip(Element cell) {
        int cx = parseInt(cell.getAttribute("data-cx"), 0);
        int cz = parseInt(cell.getAttribute("data-cz"), 0);
        int baseX = state == null
                ? (pendingPos == null ? 0 : pendingPos.getX() >> 4) : state.baseChunkX();
        int baseZ = state == null
                ? (pendingPos == null ? 0 : pendingPos.getZ() >> 4) : state.baseChunkZ();
        boolean base = cx == baseX && cz == baseZ;
        boolean selected = state != null
                && state.selection().contains(GeneratorChunkPlan.chunkKey(cx, cz));
        String stateKey;
        if (base) {
            stateKey = "informationera.generator.cell.base";
        } else if (selected) {
            stateKey = state.active()
                    ? "informationera.generator.cell.forced"
                    : "informationera.generator.cell.inactive";
        } else {
            stateKey = "informationera.generator.cell.available";
        }
        int minX = cx * 16;
        int minZ = cz * 16;
        return t("informationera.generator.map.tooltip",
                String.valueOf(cx), String.valueOf(cz),
                String.valueOf(minX), String.valueOf(minX + 15),
                String.valueOf(minZ), String.valueOf(minZ + 15),
                t(stateKey));
    }

    private static void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text == null ? "" : text);
        }
    }

    private static String t(String key) {
        return FileExplorerText.t(key);
    }

    private static String t(String key, Object... args) {
        return FileExplorerText.t(key, args);
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (RuntimeException invalid) {
            return fallback;
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String px(double value) {
        return String.format(java.util.Locale.ROOT, "%.2fpx", value);
    }
}
