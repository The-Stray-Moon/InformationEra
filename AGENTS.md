# Information Era 开发规范

项目 mod id 为 `informationera`，包名与 Gradle group 为 `cc.sighs.informationera`。当前主要客户端目标为 `neoforge-1.21.1`，其他 target 的功能完整度以实际源码为准。

## 修改边界

- 无确证版本差异的代码与共享资源放 `common/`；loader、Minecraft 版本或 ApricityUI 专属实现放对应 `targets/<target>/`。
- `shared.gradle` 直接接入 common 源码；禁止复制源码到 build、依赖 common jar 或重复添加源码根。
- 单目标改动不要波及其他版本；修改 common 后验证所有受影响目标。每个产物只对应一个 loader 和 Minecraft 版本，不制作 universal jar。
- 不通过运行时版本判断、反射分发或同名类覆盖掩盖兼容性问题；版本差异应落实到 target 源码与构建配置。
- 元数据、Mixin、access widener/transformer 和版本专属资源归 target；同路径资源只能有一个明确归属。
- 遵循现有包结构、命名和代码风格，优先复用现有服务与工具，不做无关重构或修复。

## UI 与玩家文档

- ApricityUI 页面放在目标的 `assets/apricityui/apricity/`，复用现有窗口、主题、任务栏和输入门控机制。
- 当前项目以 Java 驱动 DOM；不得让页面脚本间接增加 Rhino/KubeJS 玩家必需依赖。静态正文不要硬编码进 Java。
- 玩家文档源为 `docs/player-guide/zh_cn.md` 与 `docs/player-guide/en_us.md`，游戏内正文分别位于 `guide/zh_cn/*.html` 与 `guide/en_us/*.html`，两套各 17 页一一对应；修改功能或文档时同步两种语言、对应正文及相关语言键。
- AUI 不是完整浏览器，使用 HTML/CSS 前核对现有写法和实际支持范围，并验证鼠标、键盘、滚动与主题切换。

## 构建与验证

- 禁止使用 JUnit：不得新增、恢复或保留 JUnit 测试及其专属依赖、源码目录或 Gradle 配置。
- 单版本开发使用目标目录的 wrapper 和指定 JDK；标准验证为：
  ```bash
  ./gradlew.bat clean build
  ```
- 共享层可在根目录执行 `./gradlew.bat -p common build`，但 common 构建成功不能代替目标构建。
- 行为修改用 AutoJS 验证，并检查最终 JAR 的类、元数据和资源；目标由构建自动发现，不维护固定版本名单。
- 游戏行为必须用 AutoJS 验证：client side 验证 UI/输入，server side 验证权威状态；检查真实返回值和错误信息。构建成功、无异常或静态推测不能替代运行验证。
- AutoJS 验证必须使用 `AutoJS.background(true)` 后台模式，通过脚本操作 UI/输入，不控制真实鼠标，并将游戏音频静音；结束后恢复后台设置及临时修改的状态。
- Java/Mixin/注册内容改动需重新构建并重启后验证；脚本重载不是 Java 热替换。AutoJS、Rhino、KubeJS 仅用于开发运行配置，不打入发布依赖。
- 无法启动游戏、依赖缺失或验证受阻时明确报告，不伪称通过。

## 交付与文档

- 修改功能、依赖、支持范围、构建或工作流后，同步 README、AGENTS.md 和相关 docs。
- 不提交密钥、IDE 缓存、运行世界、日志或构建输出；不要覆盖、还原用户已有改动。
- 交付说明列出实际执行的验证、结果和遗留风险，区分已验证、未验证与阻塞事项。
- UI 类任务交付必须附上游戏内实际运行截图，通过 AutoJS 截图覆盖本次修改的主要页面及相关弹窗/状态；交付前必须查看截图核验视觉效果，不得仅以 DOM/计算样式、构建成功或静态推断替代，截图保留至交付。
- 发布前逐目标构建并验证 client/server 行为；凭据只使用环境变量，具体流程见 `docs/PUBLISHING.md`。
