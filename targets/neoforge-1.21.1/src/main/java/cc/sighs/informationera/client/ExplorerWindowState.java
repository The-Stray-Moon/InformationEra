package cc.sighs.informationera.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 独立窗口的几何持久化，落盘在 {@code config/informationera-window.json}。
 *
 * <p>每个窗口种类一条记录（资源管理器、路径规则编辑器各自记住最近位置/大小/最大化状态），
 * 互不覆盖。只保存几何，不保存标签页、当前目录等会话内容。
 *
 * <p>写入发生在玩家完成一次拖拽/缩放、切换最大化或关闭窗口时，频率很低；
 * 读取失败（文件缺失、损坏、旧格式）一律回退到默认居中窗口。旧版顶层字段按资源管理器
 * 窗口读取，升级不会丢掉玩家调好的位置。
 */
final class ExplorerWindowState {

    /** 资源管理器窗口的持久化槽位。 */
    static final String EXPLORER = "explorer";
    /** 路径规则窗口的持久化槽位。 */
    static final String RULES = "rules";
    /** 开始菜单窗口的持久化槽位。 */
    static final String START_MENU = "start-menu";
    /** 全局设置窗口的持久化槽位。 */
    static final String SETTINGS = "settings";
    /** 磁盘设置窗口的持久化槽位。 */
    static final String DISK_SETTINGS = "disk-settings";
    /** 共享窗口的持久化槽位。 */
    static final String SHARE = "share";

    private static final Logger LOGGER = LoggerFactory.getLogger("informationera/window");
    private static final String FILE_NAME = "informationera-window.json";
    private static final int FORMAT_VERSION = 2;

    private static final class State {
        ExplorerWindowGeometry.Frame frame;
        boolean maximized;

        State(ExplorerWindowGeometry.Frame frame, boolean maximized) {
            this.frame = frame;
            this.maximized = maximized;
        }
    }

    private static final Map<String, State> states = new LinkedHashMap<>();
    private static boolean loaded;
    private static boolean writeFailed;

    private ExplorerWindowState() {
    }

    static ExplorerWindowGeometry.Frame frame() {
        return frame(EXPLORER);
    }

    static ExplorerWindowGeometry.Frame frame(String slot) {
        load();
        State state = states.get(slot);
        return state == null ? null : state.frame;
    }

    static boolean maximized() {
        return maximized(EXPLORER);
    }

    static boolean maximized(String slot) {
        load();
        State state = states.get(slot);
        return state != null && state.maximized;
    }

    /**
     * 记住某个窗口的正常矩形与最大化状态。
     *
     * <p>窗口最大化时传入的是**还原后**的矩形，因此取消最大化仍然回到原来的位置。
     */
    static void remember(ExplorerWindowGeometry.Frame normalFrame, boolean isMaximized) {
        remember(EXPLORER, normalFrame, isMaximized);
    }

    static void remember(String slot, ExplorerWindowGeometry.Frame normalFrame, boolean isMaximized) {
        if (slot == null || normalFrame == null || !isValid(normalFrame)) {
            return;
        }
        load();
        states.put(slot, new State(normalFrame, isMaximized));
        save();
    }

    /** 磁盘上的记录文件路径，日志与排障用。 */
    static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    private static boolean isValid(ExplorerWindowGeometry.Frame value) {
        return Double.isFinite(value.x()) && Double.isFinite(value.y())
                && Double.isFinite(value.width()) && Double.isFinite(value.height())
                && value.width() > 0 && value.height() > 0;
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path file = path();
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            int version = root.has("version") ? root.get("version").getAsInt() : 1;
            if (version > FORMAT_VERSION) {
                // 新版本写的文件：按未知格式处理，不覆盖；等本版本真正保存时再重写。
                LOGGER.warn("Ignoring window state {}: format version {} is newer than {}", file,
                        version, FORMAT_VERSION);
                return;
            }
            if (version >= 2 && root.has("windows") && root.get("windows").isJsonObject()) {
                JsonObject windows = root.getAsJsonObject("windows");
                for (String slot : windows.keySet()) {
                    State state = readState(windows.get(slot));
                    if (state != null) {
                        states.put(slot, state);
                    }
                }
            } else {
                State legacy = readState(root);
                if (legacy != null) {
                    states.put(EXPLORER, legacy);
                }
            }
        } catch (RuntimeException | IOException malformed) {
            // 文件损坏或字段缺失：不阻止开窗，按默认居中处理，下次保存会覆盖。
            LOGGER.warn("Could not read window state {}: {}", file, malformed.toString());
        }
    }

    private static State readState(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        try {
            JsonObject object = element.getAsJsonObject();
            ExplorerWindowGeometry.Frame value = new ExplorerWindowGeometry.Frame(
                    object.get("x").getAsDouble(),
                    object.get("y").getAsDouble(),
                    object.get("width").getAsDouble(),
                    object.get("height").getAsDouble());
            if (!isValid(value)) {
                return null;
            }
            return new State(value, object.has("maximized") && object.get("maximized").getAsBoolean());
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static void save() {
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        JsonObject windows = new JsonObject();
        for (Map.Entry<String, State> entry : states.entrySet()) {
            State state = entry.getValue();
            JsonObject item = new JsonObject();
            item.addProperty("x", state.frame.x());
            item.addProperty("y", state.frame.y());
            item.addProperty("width", state.frame.width());
            item.addProperty("height", state.frame.height());
            item.addProperty("maximized", state.maximized);
            windows.add(entry.getKey(), item);
        }
        root.add("windows", windows);
        Path file = path();
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(FILE_NAME + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            writeFailed = false;
        } catch (IOException failure) {
            if (!writeFailed) {
                writeFailed = true;
                LOGGER.warn("Could not save window state {}: {}", file, failure.toString());
            }
        }
    }
}
