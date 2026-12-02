# Information Era

A Minecraft mod about the Information Era.

- mod id：informationera
- Java 包名 / Gradle group：cc.sighs.informationera
- 作者：Tower of Sighs
- 许可证：GNU General Public License v3.0

前置：https://www.mcmod.cn/class/25355.html

## 项目状态

Information Era 将玩家库存组织成文件与文件夹。资源管理器、存储卡及游戏内存取目前主要实现在 NeoForge 1.21.1；其他 target 是开发入口，不代表功能已移植。详见[产品设计](docs/PRODUCT_DESIGN.md)。

资源管理器界面使用 AUI 1.3.2 内置的 `t01-ore` 主题，按钮、输入、开关、菜单、对话框、表格、列表、空状态、工具栏和标签页尽量复用主题核心组件，应用 CSS 只保留布局、层级和状态；开始菜单与任务栏浮层同样跟随主题。

同一 `ItemKey` 的多个文件只是同一份库存的别名。资源管理器里“取出到物品栏”或拖到容器槽位时，如果这次取出会清空库存且该物品有多个文件别名，服务端先返回一次性确认票据，由 AUI 模态框让玩家选择：移除全部别名、保留当前点选的文件（数量显示 0，其它常规/回收站别名移除）或取消。只有服务端判定“确实会取空、别名多于一个、目标放得下、点选文件真实属于该物品”才弹框；部分取出、数量不足以取空或只有一个文件时直接执行。确认时服务端重新计算实际能放入的数量，只能放入一部分时只做部分取出并保留全部别名；票据短时有效、取用即失效，并绑定玩家、储存卡、点选文件与库存/别名快照，双击确认或网络重放不会复制物品。

资源管理器的筛选窗格与预览窗格互斥，占用同一个右侧位置。筛选支持按物品标签、模组 id、创造标签页、关键词复合过滤：同类条件取并集，不同类之间取交集，并与顶部搜索框同时生效。“展开所有子文件夹”会在当前目录中平铺显示整棵子树的物品，但条目的真实位置不变，右键菜单、路径、属性与拖拽仍按实际父文件夹操作。顶部“物品去重”只做视觉去重：在搜索和筛选之后按真实 ItemKey（含组件）保留一个代表，不合计库存、不删除文件夹、不修改磁盘数据。各类条件都支持多值 chip、自动补全、回车提交和弹窗选择；弹窗依次展示模糊搜索、已选条件、高频使用、最近使用与当前目录候选，使用历史全存档通用，保存在 `config/informationera-client.toml`。标签和模组始终按实际英文 ID 匹配；创造标签页按当前本地化名称显示和补全，安装 JECh 时支持全拼/首字母，未安装时按本地化原名子串匹配，写入 chip、模板和配置的仍是稳定 registry ID。

“关键词”条件位于创造标签页之后、模板之前，候选来自当前范围全部物品的真实本地化名称（不使用磁盘文件的自定义名）：英文按完整词且不区分大小写，中文取有界的连续汉字子串，名称中段的有效词组同样进入候选，不做前后缀语义排除；按不同物品种类的名称包含次数排序，同频优先较长的完整词。展开子目录会随既有范围扩大候选，切换语言会刷新名称和候选。关键词与其他条件一样支持 chip、补全、回车、五区弹窗和模板快照；旧模板仍可加载。

NeoForge 1.21.1 提供可选的精妙背包（Sophisticated Backpacks）联动，其他 target 尚未移植。玩家物品栏、盔甲栏、副手或 Curios 饰品栏里带着的每一只精妙背包都会在资源管理器中显示成一块独立磁盘，磁盘名和图标直接使用背包物品自己的名称与模型/颜色，而不是固定的文件夹或储存卡贴图。背包磁盘使用服务端首次见到该物品时写入物品自定义数据的稳定 UUID 作为身份，不依赖名称或槽位；同一只背包在换槽、改名、掉落再拾取后仍是同一块盘。储存卡磁盘继续使用原来的裸节点 id，背包磁盘使用 `bp:<uuid>:` 前缀，二者在同一窗口里并列显示。

NeoForge 1.21.1 同时提供第三方磁盘接入 API（其他 target 尚未移植）：第三方只需实现带 `@InformationEraDiskProvider` 的 `DiskProvider`，在 `register(DiskRegistry)` 里注册 `ItemDiskProvider`，不需要监听启动事件。Information Era 在 common setup 用模组扫描数据发现并冻结注册表；构造失败、`register` 抛错或类链接失败只跳过该 provider，重复稳定 ID 不会覆盖先注册的磁盘。磁盘身份使用 `DiskId` 命名空间值（储存卡 `card`、背包 `bp:<uuid>`、第三方 `namespace:path`），协议中的旧储存卡 id 与 `bp:<uuid>` 继续解析。框架每次重新扫描玩家主物品栏、盔甲、副手与 Curios，`DiskInfo` 只暴露稳定 ID、`Component` 名称、`ItemStack` 图标副本与能力；`InformationEraNeoForge121.getPlayerDisks` / `findDisk` / `withDisk` 是当前入口，`withDisk` 回调里的 NeoForge `IItemHandler` 只在本次回调有效，储存卡等数量型磁盘返回 `null` 并保留原有长数量/别名语义。精妙背包只作为内置 provider 的薄隔离适配器，公共 API 不出现其类型；完整示例与限制见[磁盘 provider API](docs/DISK_PROVIDERS.md)。

背包磁盘的物品数量始终来自精妙背包自己的 `InventoryHandler`：资源管理器的存/取/彻底删除直接调用真实背包库存，按本体容量、物品组件、堆叠上限和部分接收处理，不建立第二份库存或影子副本；背包满时只扣除实际接收的数量。每次打开、状态刷新和操作前都会扫描背包真实内容并同步到布局：已有文件保留玩家设置的文件夹、名称和位置，只为从未见过的物品种类在根目录新建文件；外部拾取、管道输入、背包界面里的移动以及取出都会通过周期状态刷新反映到资源管理器。文件夹、文件别名、回收站和布局元数据按背包 UUID 保存在世界 `informationera_data` 的 `backpacks` 段，物品本身仍只在背包里。禁止把背包放进它自己或形成嵌套循环；除自定义磁盘身份外，还比较精妙背包真实 contents UUID，因此不同自定义身份指向同一份背包库存时同样拒绝；读取失败、深度超限或递归路径出现循环时一律按“无法证明安全”拒绝嵌套。跨磁盘拖拽会被客户端和服务端同时拒绝，避免复制或误写另一块盘。联动由服务端 COMMON 配置 `config/informationera-common.toml` 的 `[backpackIntegration] enabled` 控制，默认开启；关闭后服务端不扫描背包、不创建/更新布局、不移动物品，客户端只按服务端下发的磁盘渲染。未安装精妙背包/核心、配置关闭、标准 `Capabilities.ItemHandler.ITEM` 能力缺失或不兼容时，所有背包入口安全 no-op/拒绝请求，不把第三方库存当作空库存对账。标准 ItemHandler 能力只用于识别与兼容性闸门：精妙背包在 contents UUID 未建立时通过能力返回 `EmptyItemHandler`，建立后返回 Input/Output 过滤视图，均不等价于完整库存，因此真实双向存取仍由最小隔离适配器调用背包自身完整库存。精妙背包和核心只作为 `compileOnly` 编译依赖与开发运行依赖，不进入发布 jar。

NeoForge 1.21.1 支持可安装到开始菜单的 Path Rules Chip。任务栏中 Explorer 右侧的 Path Rules 按钮、以及开始菜单芯片槽旁的“打开路径规则”按钮，会打开与资源管理器同级的独立规则窗口（可拖动、缩放、最大化/最小化），左侧是规则列表，右侧是规则编辑器。编辑器复用资源管理器的完整筛选视图：搜索、展开子目录/去重开关、标签/模组/创造标签页/关键词 chips、补全、候选弹窗、高频/最近历史、模板 chip 与五区模板选择弹窗都由同一套 `ExplorerFilterPanel` 渲染，模板也可在编辑器中另存；目标文件夹必须通过 Windows 式目录树/面包屑/搜索选择器选择，不提供手输路径作为唯一入口。规则支持启用/禁用、优先级上下移、增加/复制/删除、撤销/重做、脏状态、校验、保存/还原和状态冲突提示。

芯片外观仍使用现有物品模型与贴图；规格要求的新贴图未随本轮输入提供可编程读取的附件，因此没有替换、重绘或用旧图冒充新图，贴图更新处于阻塞状态（见交付说明）。

每枚芯片携带持久 UUID 数据组件，规则集、根兜底目标、自动整理开关和自动建目录开关都按这个 UUID 在服务端 SavedData 中分片；换芯片就是整份切换配置，同一枚芯片在设备、玩家和重载世界之间保持同一套规则。客户端提交的 chip id / revision 必须与设备里真实安装的芯片身份一致，服务端只从 `DeviceSlots.pathRuleChip` 的真实组件读取身份；新芯片实例的 UUID 由服务端在首次装入时生成并同步回设备，客户端伪造 id 不能覆盖别的芯片。老存档里没有 UUID 的芯片在首次装入时安全补 ID；旧版按玩家保存的规则只迁移到该玩家第一次使用的芯片。

根目录兜底规则永久存在且只有一条：模板由服务端固定（显式 `*` 通配条件，不是空条件）、优先级固定最低、不能删除/复制/禁用或调整优先级，只有目标文件夹可编辑；其它规则都不命中时它才生效。空白芯片第一次真正装入设备后，设备界面会直接弹出独立初始化弹窗（不需要先打开规则窗口；开始菜单也保留“初始化芯片”重入口），玩家选择标签/模组/创造标签页/名称首字母四种动态分类方式之一（中文名称按 ICU 拼音首字母，使用服务端语言），并用复选框决定分类树是否从磁盘根下的“自动归类”文件夹开始；由此产生的特殊规则条件不可编辑、不可预览，但分类方式、分类树基准和启用状态之后都能在规则详情中修改并随芯片保存，它排在用户规则之后、根兜底之前。复选框默认勾选；旧存档芯片没有该字段时按未勾选恢复，保持分类树原先直接在磁盘根的行为。取消初始化会保持芯片空白并记住本次插入会话的取消状态，连续状态包不会反复弹；换芯片时清掉旧弹窗并按新芯片重新判断，确认请求始终使用当前绑定 chip id。用户规则最多 16 条，按优先级从高到低执行（同优先级保持面板顺序），目标必须是当前磁盘里真实存在的普通文件夹或可由名称链安全重建的目标（回收站及其内部文件夹不可作为目标），没有任何条件的模板会被拒绝。服务端为每条规则分配稳定 id，并以 revision 校验整份快照：过期提交、未知/重复 id 会被整份拒绝，客户端不能注入其它规则；保存被拒时面板保留草稿并显示原因。规则目标同时保存文件夹 id 与恢复名称链：id 有效时重命名/移动不会断规则；id 因删除失效且自动建目录开启时，才按路径逐层创建或复用同名文件夹，显式拒绝 `..`、非法字符、回收站同名项和超深路径。自动建目录默认开启，可按芯片关闭；关闭后缺失目录让对应规则安全失败、物品留在物品栏。

特殊规则按物品事实动态分类：标签模式取物品最深层标签生成确定路径（如 `c:ores/iron`），模组模式取注册命名空间，创造标签页模式取标签页显示名，首字母模式取名称首字母（CJK 按拼音）；没有分类值、没有字母或读取失败时安全落到当前分类树基准，创造标签页无归属时落到基准下的 `No Creative Tab`。分类树基准固定从磁盘根计算，勾选复选框时追加 `Auto Categorization` 层，绝不使用根兜底规则的 `rootDestination`；兜底规则的目标仍独立配置。动态目录同样遵守自动建目录开关：关闭时只使用已存在的同名目录（包括自动归类层），缺失则规则不命中并保留物品。自动整理启用后服务端每 10 tick 对比一份“整包物品总数”基线，只把新进入玩家物品栏的数量（拾取、合成、从容器取出）按首条匹配规则入库，并从主物品栏索引 9–35 扣数量；启用前已有的物品、快捷栏 0–8、护甲、副手、光标/2x2 合成格里的临时移动以及物品栏内部的移动都不会被自动存入。容器或光标未清空期间基线只升不降，关闭菜单后才回落。目录解析/创建、容量校验、磁盘入账与物品栏扣减在同一快照事务内完成：目标建到一半失败、入库失败或扣物异常都回滚磁盘并保留物品。筛选快照在服务端按物品标签、模组命名空间、创造标签页、物品注册 ID/显示名匹配；搜索与英文关键词按完整词/通配符的近似语义处理，不使用 JECh 拼音，专用服务器上的中文显示名可能与客户端不一致。其余 target 尚未移植。

资源管理器支持单层分组：保留名称、修改日期、创建日期、类型、数量、作者六个旧依据，并新增来源模组、稀有度、当前耐久状态（待修理/已磨损/完好/无耐久）、实际堆叠上限、附魔状态（区分装备附魔与储存附魔）和真实父文件夹。先应用搜索、筛选与去重，再分组；组身份由稳定依据 ID 与桶 ID 组成，标题本地化，组序按自然序并可单独反向，组内排序继续跟随详情表头。组头显示当前结果条目数，支持按组选中、折叠和全部展开/折叠。“排序 → 分组依据”提供常用项与可搜索的“更多分组依据…”弹窗（常规/物品属性/位置/扩展，带示例）；详情表头可对支持分组的列直接分组或取消。分组依据与组序按文件夹保存，并纳入默认视图模板；旧配置中的短分组名会迁移，折叠状态只在本次会话保留。第三方模组可通过 `@ExplorerColumns` 为详情列声明可选分组规则，或注册无表头的独立依据；接入与能量区间示例见[详细信息列 API](docs/EXPLORER_COLUMNS.md)。

NeoForge 1.21.1 提供可选的 JEI/EMI 集成（其他 target 尚未移植）。资源管理器右键菜单可查看当前选中的单个物品文件的配方与用途，默认快捷键为 `Alt+R` / `Alt+U`；多选或文件夹不提供这两个动作，避免误触。双击物品文件默认也查看配方，可配置关闭，关闭后仍走原来的打开/选择行为。JEI/EMI 页面悬停物品时可按 `Alt+F` 唤起资源管理器并按该物品含组件的 `ItemKey` 精确搜索（搜索框显示物品名，结果来自整张磁盘并自动选中命中项）。三项客户端开关位于 `config/informationera-client.toml`：`doubleClickViewsRecipe`（双击查看配方）、`hideExplorerOnRecipeViewer`（浏览器真正打开界面后最小化资源管理器，可从任务栏恢复）、`showDiskCountInTooltips`（物品提示追加已同步的磁盘数量，包含 JEI/EMI 的配方与物品列表提示），前两项默认 `true`，工具提示数量默认 `false`。JEI/EMI 只作为 `compileOnly` 编译依赖和开发运行依赖，不进入发布 jar；两者可同时安装，按 JEI 优先、EMI 其次的顺序各用官方 API 独立适配，一次只打开一个界面；未安装时所有入口安全 no-op。工具提示数量只读取服务端同步的磁盘镜像，不伪造库存。

筛选窗格采用紧凑布局，条件输入框与文件夹搜索框复用同一 240px 常规宽度，并保持相同的高度、字体和垂直/左侧内边距；窗格窄于该宽度时输入框按可用空间收缩。顶部“清除”按钮一键清空搜索、条件 chip、平铺/去重开关和当前应用模板，但保留已保存模板与使用历史。底部可将搜索框、标签/模组/创造标签页稳定 ID、关键词、平铺与去重开关整体保存为筛选模板。模板全存档通用，模板列表与使用历史同样保存在该客户端配置文件中；应用模板会完整替换当前规则，手工修改任一条件后不再标记为完全匹配。模板同样支持输入补全、chip 和五段式选择弹窗（搜索、当前应用、高频、最近、全部模板）。

构建框架基线：[SighsTemple `73d8e5e`](https://github.com/Tower-of-Sighs/SighsTemple/commit/73d8e5e68694cb7a5c3a1f5ef6208176b4f36ffc)。

以下矩阵在初始化时从实际 target 目录及 `ci.properties` 生成。CI 启用仅表示会参与验证，不等于已验证支持；后续增删版本或改变工具链时同步维护本表。

| Target | Gradle JVM | CI 配置 | 项目验证状态 |
| --- | --- | --- | --- |
| fabric-1.20.1 | JDK 17 | true | 构建与共享测试通过；游戏内待验证 |
| fabric-1.21.1 | JDK 21 | true | 构建与共享测试通过；游戏内待验证 |
| fabric-26.1 | JDK 25 | true | 构建与共享测试通过；游戏内待验证 |
| forge-1.18.2 | JDK 21 | true | 构建与共享测试通过；游戏内待验证 |
| forge-1.19.2 | JDK 21 | true | 构建与共享测试通过；游戏内待验证 |
| forge-1.20.1 | JDK 21 | true | 构建与共享测试通过；游戏内待验证 |
| neoforge-1.21.1 | JDK 21 | true | 构建与共享测试通过；游戏内待验证 |
| neoforge-26.1 | JDK 25 | true | 构建与共享测试通过；游戏内待验证 |

## 开发与构建

开发规范见 [AGENTS.md](AGENTS.md)。共享业务与资源位于 `common/`；loader / Minecraft 差异位于 `targets/<loader>-<version>/`。所有 target 直接编译 common 原源码，不引用共享 jar，也不等待复制到 build 目录。

- 单版本：IDEA 打开对应 target 目录，使用该目录的 wrapper 和矩阵声明的 JDK。
- 全版本：IDEA 打开 `idea-workspace/`；当前主版本为 **neoforge-1.21.1**，配置的 Gradle JVM 为 **JDK 21**。该值来自 target 描述文件，仍须核对工作区 wrapper 与所用 JDK 的兼容性。
- 工作区只完整导入主 target。其他版本、文档、脚本及根配置作为仓库浏览内容展示，不承诺非主版本的 API 补全。common 源码只归属主 target，不额外关联根工程、common 或其他完整 target。
- 切换主版本修改 `idea-workspace/gradle.properties` 的 `workspace_main_target` 后重新加载 Gradle。composite build 共用工作区的 Gradle/JVM，不使用被包含 target 的 wrapper；若不兼容，独立打开 target 或调整工作区工具链。
- 普通 common 内容修改无需运行源码同步任务；变更 Gradle 配置或 `commonJava` 排除规则后需重新加载 Gradle。

在所选 target 目录执行：

```powershell
.\gradlew.bat clean build
.\gradlew.bat verifyHotDebug
.\gradlew.bat runClient
# 或 runServer；Minecraft EULA 必须由用户阅读并接受
```

在仓库根可执行 `./gradlew -p common build` 单独检查共享层，但不能替代目标矩阵验证。根 `-Ptarget=<目录名> build` 调用该 target 的独立 wrapper；`-PallTargets=true build` 自动选择已启用且 `ci.java` 不高于当前 Gradle JVM 的目标，并打印跳过项。最低 JDK 筛选不保证旧 wrapper 支持任意新版 JDK，必要时分别构建。根 `build` 默认只验证 common。

## AutoJS 热调试与热执行

运行时调试必须使用 AutoJS，不得仅凭源码推断、临时日志或构建成功宣称游戏行为正确。

每个 target 的 `debug_*` 属性声明来自 Sighs Maven 的 AutoJS、Rhino 及可用的 KubeJS。具体版本和模式以该 target 配置为准；没有 `debug_kubejs` 时仅用 Rhino，不假设存在 KubeJS 事件或 `kubejs_log`。调试依赖仅用于开发游戏运行，不嵌入发布 jar，不成为玩家端必需依赖。

1. 使用相应 JDK 执行 `verifyHotDebug`，再启动 target 的游戏实例。
2. 默认 `GET http://127.0.0.1:25585/health` 探活，通过 MCP 客户端连接 `http://127.0.0.1:25585/mcp`，先调用 `status` 确认 side 和引擎模式。
3. 用 `eval_js` 执行短脚本，例如 server side 的 `AutoJS.snapshot()`；检查 `isError`、`ok`、`diagnostics`，触发行为后回读状态并形成断言。界面和输入用 client，权威世界修改用 server。
4. 修改脚本用 `reload_scripts`；KubeJS 模式结合 `kubejs_log` 检查错误，Rhino 模式重建作用域后重新注入验证脚本。配方、标签等按需另做 `/reload`。
5. Java、Mixin 和启动期注册内容不能靠脚本热重载替换，需构建重启后再用 AutoJS 验证。

配置位于游戏目录 `config/autojs.json`；多实例用 `AUTOJS_PORT` 分配不同端口。端点默认可执行任意 Java，只用于本机开发，不得暴露公网或玩家生产环境。共享机器配置 token，请求带 `Authorization: Bearer <token>`，不提交凭据。完整操作手册可从 AutoJS 发布 jar 提取 `SKILL.md`。仓库或端点不可用时明确记录阻塞，不用本地替代 jar 冒充远端验证。

## 发布与维护

向 `main` 推送提交后，GitHub Actions 会使用 JDK 21 在 `targets/neoforge-1.21.1/` 运行 `clean build`，测试通过后将 NeoForge 1.21.1 jar 上传到该提交对应的 GitHub Release。Release 标签格式为 `v<mod_version>-<短提交号>`；附件名在模组版本后追加 UTC `HHMMSS` 六位时间，例如 `InformationEra-neoforge-1.21.1-1.0.2-142530.jar`。重新运行同一提交的工作流会更新同一 Release 的 jar，并清理该版本较旧的时间戳附件。此工作流只发布 GitHub Release，不会发布到 CurseForge、Modrinth 或 Maven；本地 commit 必须 push 后才会触发。

- curseforge: project ID not configured in root gradle.properties; environment overrides and credentials remain unverified.
- modrinth: project ID not configured in root gradle.properties; environment overrides and credentials remain unverified.

发布前验证承诺支持的每个 target：构建、检查 jar 的 metadata/共享类/资源、使用 AutoJS 做最小 client 和 dedicated server 行为验证，并记录实际范围。初始化没有运行这些验证，不得把上表的待验证状态当作兼容性承诺。

- [发布指南](docs/PUBLISHING.md)
- [磁盘 provider API](docs/DISK_PROVIDERS.md)
- [维护流程](docs/MAINTENANCE_WORKFLOW.md)
- [自动发现与新增 target](docs/CI_TARGET_DISCOVERY.md)
- [版本迁移参考](docs/version-differences/README.md)

工程来源：[开发框架](https://github.com/Tower-of-Sighs/SighsTemple)。本 README 与 AGENTS.md 已转为项目文档，后续由项目维护者更新，不再运行初始化脚本覆盖。
