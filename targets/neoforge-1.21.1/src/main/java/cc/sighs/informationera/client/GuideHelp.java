package cc.sighs.informationera.client;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

/**
 * 手册入口的小工具：菜单文案、{@code data-guide-topic} 点击绑定和双语 label/title。
 *
 * <p>静态按钮只写主题 token 和语言键，点击统一走文档捕获阶段，避免各控制器复制导航逻辑，
 * 也避免点击继续触发窗口拖动、筛选面板或原生槽位。动态生成的菜单项仍由宿主自己的
 * {@code CtxEntry} / 弹层结构创建，这里只负责文案和打开主题。
 */
final class GuideHelp {

    static final String TOPIC_ATTRIBUTE = "data-guide-topic";
    static final String LABEL_ATTRIBUTE = "data-guide-label-key";
    static final String TEXT_ATTRIBUTE = "data-guide-text";
    private static final String DEFAULT_LABEL_KEY = "informationera.guide.help.title";

    private GuideHelp() {
    }

    static String menuLabel(GuideTopic topic) {
        return FileExplorerText.t(topic == null ? DEFAULT_LABEL_KEY : topic.labelKey());
    }

    static void open(GuideTopic topic) {
        GuideWindowController.openTopic(topic);
    }

    /** 只绑定一次：在文档捕获阶段处理所有当前或以后渲染的 {@code data-guide-topic}。 */
    static void install(Document document) {
        if (document == null) {
            return;
        }
        document.addEventListener("click", event -> {
            Element help = helpElement(event.target);
            if (help == null) {
                return;
            }
            GuideTopic topic = GuideTopic.byToken(help.getAttribute(TOPIC_ATTRIBUTE));
            if (topic == null) {
                return;
            }
            event.preventDefault();
            event.stopImmediatePropagation();
            open(topic);
        }, true);
    }

    /** 语言切换后刷新静态帮助按钮的 aria/title/text，不重建菜单或窗口。 */
    static void localize(Document document) {
        if (document == null) {
            return;
        }
        for (Element help : document.querySelectorAll("[" + TOPIC_ATTRIBUTE + "]")) {
            String key = help.getAttribute(LABEL_ATTRIBUTE);
            String label = FileExplorerText.t(key == null || key.isBlank() ? DEFAULT_LABEL_KEY : key);
            help.setAttribute("aria-label", label);
            help.setAttribute("title", label);
            if (help.hasAttribute(TEXT_ATTRIBUTE)) {
                help.setTextContent(label);
            }
        }
    }

    private static Element helpElement(Object target) {
        if (!(target instanceof Element element)) {
            return null;
        }
        return element.closest("[" + TOPIC_ATTRIBUTE + "]");
    }
}
