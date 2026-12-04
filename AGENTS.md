# Information Era 开发规范

项目 mod id 为 informationera，Java 包名 / Gradle group 为 cc.sighs.informationera。功能与目标配置见 [README](README.md)。本工程已完成初始化；不得再次运行初始化脚本覆盖维护者编辑的文档。初始化不是构建、兼容性或运行行为验证，禁止编造已通过的测试和功能。

## 架构与修改边界

- 默认将没有确证 loader / Minecraft 版本差异的代码与资源放在 `common/`，允许引用 Minecraft 和 loader 类型；平台类型依赖本身不是拆分理由。
- 只有阅读实际源码/API 确证差异后，才将相应实现移到 target；差异记录在 target 的 `commonJava { exclude 'path/to/File.java' }`，只排除共享来源文件，不排除 target 的替代实现。
- `shared.gradle` 直接将 common 原文件接入 target 源码集。禁止复制源码到 build、依赖 common jar、重复添加 common 源码根或使用 `project(':common')`。
- 不以运行时版本判断、反射分发或 classpath 同名类覆盖隐藏兼容性问题。每个产物只对应一个 loader 和 Minecraft 版本，不发布 universal jar。
- 单 target 改动限定在该目标；common 改动需验证所有受影响目标。不得顺手修改其他版本或未经验证统一 API。
- 共享资源放 common；metadata、Mixin 配置、access widener / transformer 和版本专属资源放 target。同路径资源明确唯一归属，不依赖覆盖顺序。
- 共用模组元数据放根 `gradle.properties`，版本、loader、JDK 和 `debug_*` 放 target 属性。普通本地 jar 放目标 `libs/`，不假定存在传递依赖。
- 插件和运行配置归 target；通用源码接入、热调试、发布逻辑分别复用 `gradle/target-conventions/shared.gradle`、`hot-debug.gradle`、`publish.gradle`。

## IDE 与构建

- 单版本开发独立打开目标目录，使用其 wrapper 与 `ci.properties` 指定的 JDK。
- 全版本浏览打开 `idea-workspace/`，当前配置主版本为 neoforge-1.21.1（JDK 21）；修改主版本以工作区属性为准。主模块唯一管理 common，浏览模块覆盖文档、根配置、脚本和其他 target，不承诺非主版本 API 补全。
- 不额外关联独立 common、根构建或其他完整 target；浏览根排除主 target、common/src、缓存及运行产物。common 内容修改应直接反映到目标索引，构建配置与排除规则修改后重新加载 Gradle。
- 工作区 composite build 共用工作区 Gradle/JVM，不使用被包含目标的 wrapper；切换前检查兼容性，非主版本用独立 wrapper 验证。
- 根和 CI 自动扫描 targets，禁止维护固定版本名单。`ci.enabled` 是验证配置，不是兼容性证据。新增目标遵循 [自动发现指南](docs/CI_TARGET_DISCOVERY.md)。
- 标准验证：target 目录执行 `clean build`；共享层可执行根 `./gradlew -p common build`，但单独 common 成功不代表目标矩阵通过。产物需检查 metadata、共享类、资源及版本范围。

## 必须使用 AutoJS 热调试

- 游戏运行时调试与行为验证必须用 AutoJS：先 `verifyHotDebug` 解析依赖，再启动实例，通过 `status` 确认可用 side 和模式，用 `eval_js` 触发行为并回读真实状态、执行可重复断言。
- 每次检查 `isError`、`ok`、`diagnostics`；不能以无异常、构建成功或静态推测代替运行验证。记录 target、引擎、side、脚本和实际返回结果。
- server side 负责权威世界状态；client side 负责 UI/输入。所有代理（含子代理）的客户端 UI 验收只允许通过 AutoJS 后台模式进行：先执行 `AutoJS.background(true)` 并确认成功，再在游戏内操作、回读状态、截图并留证。禁止保留、创建或运行任何控制系统/游戏鼠标、键盘或窗口输入的测试脚本；发现现存此类脚本应删除。禁止移动或点击系统鼠标、模拟桌面键盘、抢占焦点、移动宿主窗口、发送原生窗口输入消息或调用 GLFW 指针定位；即使通过 AutoJS 间接调用也禁止。后台模式无法验证的项目标记为未验证并停止该项，不得切换前台或使用替代输入工具。
- 修改脚本使用 `reload_scripts`；有 KubeJS 时配合 `kubejs_log`，仅 Rhino 时重建作用域后重新注入脚本，不假定存在 KubeJS 事件。配方、标签、战利品表按需另做 `/reload`。
- Java/Mixin 改动和新增启动期注册内容需重新构建、重启，再用 AutoJS 验证；脚本重载不是 Java 热替换。
- AutoJS、Rhino、可用的 KubeJS 仅进入开发游戏运行配置，不进入 common 编译依赖、发布 jar 或玩家必需 metadata。Forge 生产 jar 使用重映射配置并显式补齐依赖，不直接加入普通 runtimeOnly。
- 默认端点 `http://127.0.0.1:25585/mcp`，`/health` 探活；配置在游戏目录 `config/autojs.json`，多实例使用 `AUTOJS_PORT`。从 AutoJS jar 提取 `SKILL.md` 查详细用法，不依赖维护者机器上的绝对路径。
- 任意代码执行端点只供本机开发，禁止暴露公网或玩家生产环境；共享环境设置 token，不提交凭据，不操作无关世界/文件。首次 Minecraft EULA 必须由用户阅读并接受。
- 仓库不可访问、依赖缺失、游戏或端点不能启动时记录具体阻塞，不能静默改用本地替代物或伪称验证完成。

## 发布、文档与交付

- 发布前逐目标完成构建与对应 client/server 行为验证，检查最终 jar；发布平台 ID 和凭据按 [发布指南](docs/PUBLISHING.md) 配置，token 只用环境变量。
- `mod_license` 元数据声明不自动替换 LICENSE 正文，维护者需核对正文、依赖和素材授权。不凭许可证参数声称完成法律授权检查。
- 修改功能、支持范围、依赖、工具链或工作区配置后同步 README、AGENTS.md 与相关 docs；文档归维护者管理，不自动重写整个文件。
- NeoForge 1.21.1 精妙背包联动（可选依赖）：每只带在物品栏/盔甲/副手/Curios 的背包显示为独立磁盘，名称/图标取背包物品本身；身份用服务端写入物品自定义数据的稳定 UUID，不得用名称或槽位推导。数量只能来自真实精妙背包 `InventoryHandler`，存/取/彻底删除必须直接走真实 handler，尊重本体容量、组件、堆叠上限与部分接收，禁止第二份库存、影子库或复制；布局（文件夹/文件名/回收站）按 UUID 持久化，扫描只更新数量和为全新种类在根目录建文件，不得重置已有分类。禁止背包自套/循环（比较自定义身份与真实精妙背包 contents UUID；读取失败、深度超限、递归路径循环时 fail-closed 拒绝嵌套）；跨盘操作必须走真实数量转移票据，不得复制库存或影子库，同真实储存身份、嵌套、过期/重放和容量/存取限制必须安全拒绝。联动由服务端 COMMON 配置 `config/informationera-common.toml` 的 `[backpackIntegration] enabled` 控制（默认开启）；关闭、未安装任一精妙模组、标准 `Capabilities.ItemHandler.ITEM` 能力缺失/不兼容时不得扫描/写物品或布局、不得把第三方库存当空库存对账，必须安全 no-op/拒绝。能力只用于识别；SB 能力在 contents UUID 未建立时返回 EmptyItemHandler、之后返回 Input/Output 过滤视图，不是完整库存，真实存取必须走最小隔离适配器。该模组与核心仅 compileOnly/开发运行，不进入发布 jar。
- NeoForge 1.21.1 Path Rules 多容器规则：任务栏/设备界面的规则按钮打开独立规则窗口（可拖动/缩放/最大化），编辑器复用 `ExplorerFilterPanel` 的完整筛选视图与五区模板选择弹窗。芯片是工作区，芯片与每块可访问磁盘各自是独立规则容器；窗口默认空白，打开/重开都不自动载入芯片或上次容器，普通容器列表/状态推送只刷新数据、不激活草稿，空白状态不显示虚构规则/详情也不能保存。只有工具栏“打开…”（Ctrl+O）与“保存到…”（Ctrl+Shift+S）打开模态对话框（显示真实芯片/磁盘名，不显示 UUID，取消不读写）才能加载或保存。从任意容器加载的完整草稿可另存到同一容器或另一容器，源/目标 revision 独立校验；跨容器另存时目标重新分配全部用户规则 id，不能复用/串写源容器 id，目标已有内容需模态确认覆盖；换源或关窗丢弃脏草稿同样使用可取消的模态确认。空白芯片保留初始化语义；没有芯片但有磁盘时仍可打开并使用磁盘容器。芯片容器按真实芯片 UUID，储存卡按真实 card UUID（不能用通用 `card` 别名），背包/第三方盘按稳定 `DiskId` 实例身份；服务端每次都从真实设备物品/当前持有盘重新解析，拒绝伪造、已卸下、换盘、换芯片和陈旧 revision，并保留客户端草稿。规则不再绑定磁盘或文件夹节点 id：每条规则只保存相对执行磁盘根的可移植名称链（根 `/`，输入可为 `/材料/Ores`），目标可手输或用任一磁盘的目录选择器浏览并自动转换为该盘相对路径；保存不创建目录，自动建目录开关只在执行时决定创建，关闭时缺失目录安全失败并保留物品。特殊动态分类仍相对执行磁盘根，不使用根兜底目标。自动整理只使用**每块磁盘自己的已保存规则**，芯片工作副本不产生额外入库；多盘规则按储存卡优先、其余 `DiskId` 排序的稳定顺序选择，每件新物品最多成功入库一次，不自动改写其它盘，槽位型磁盘走真实 `DiskBackend.insert` 并只按实际接收量扣物品栏。旧 v4 芯片规则迁移时优先使用已保存名称链；只有 folderId 没有名称链的非根目标会禁用并尽量关闭自动整理，绝不静默改成根造成误存。拒绝 `..`、回收站、非法/超深路径；任何运行行为必须按上方 AutoJS 后台要求验证，纯单元测试不能替代游戏内验证。
- NeoForge 1.21.1 第三方磁盘 provider API（其他 target 未移植）：第三方只实现带 `@InformationEraDiskProvider` 的 `DiskProvider` 并在 `register(DiskRegistry)` 注册 `ItemDiskProvider`，不监听启动事件；`common setup` 用 `ModFileScanData` 发现、逐 provider 捕获 `Throwable`/`LinkageError`、扫描后冻结，构造/注册失败只跳过该 provider，重复 `DiskId` 不覆盖先注册者。`DiskId` 必须是稳定命名空间值（储存卡 `card`、背包 `bp:<uuid>`、第三方 `namespace:path`），协议保持旧 id 兼容；`DiskInfo` 只含稳定 ID、`Component` 名称、`ItemStack` 图标副本与能力。对外入口 `InformationEraNeoForge121.getPlayerDisks/findDisk/withDisk` 每次重新解析玩家当前仍持有的盘，回调里的 NeoForge `IItemHandler` 只在本次有效；储存卡是 `QUANTITY` 盘，`itemHandler()` 返回 null 并保留长数量/别名语义。框架扫描主物品栏、盔甲、副手与 Curios；`ItemDiskProvider.itemHandler` 必须返回完整真实 handler，不能返回能力过滤视图，失败/卸下/配置关闭一律安全拒绝且不回退。精妙背包只作为内置 provider 的薄隔离适配器，公共 API 与网络/资源管理器不得出现或按 `BackpackDisk` 具体类型分支；可选模组类不进入发布 jar。接入示例见 [disk providers](docs/DISK_PROVIDERS.md)。
- NeoForge 1.21.1 储存发生器（可选精妙存储联动）：新增方块/物品 `informationera:storage_generator`，只能放在精妙存储控制器正上方，方块实体由权威 `ServerPlayer` 放置写入 owner UUID 与一次性发生器 UUID，非玩家放置移除，不从物品数据推断 owner。世界级索引保证一个控制器最多一台真实发生器、一个位置一台；旧记录只有在方块/方块实体可证明不存在时才能被替换。磁盘身份固定为 `informationera:storage_generator/<uuid>`，真实库存始终是控制器标准 `Capabilities.ItemHandler.BLOCK`（null side）handler，不建第二份库存或快照；布局由现有 `PlayerDiskStore` 按稳定 id 保存，数量每次从真实 handler 同步。只有控制器与 `getStorageBlockPositions()` 报告的全部储存块都在已加载区块且方块实体存在时才挂载，任一未加载即 fail-closed 无磁盘，绝不当空网络；首版只强加载发生器自身区块，不 ticket 跨区块储存。强加载使用 NeoForge `TicketController` 并在拆除/校验时释放，不调用 `setChunkForced`；服务端启动后按索引校对。磁盘只对 owner 在 `getPlayerDisks/findDisk/withDisk` 可见，不能进入共享系统；发生器不改变精妙存储自身对控制器/管道的访问规则，文档需明确边界。可选依赖仅 `compileOnly` + 开发 `runtimeOnly`，发布 jar 不含精妙存储类；未安装任一精妙模组时仍正常启动，磁盘不可用。精妙类型只在隔离适配器内使用，不新增公开 provider API、反射或影子库存。
- NeoForge 1.21.1 客户端确认弹窗策略：`config/informationera-client.toml` 的 `[prompts]` 统一控制所有真正确认类弹窗，默认全部 `ASK`。分项为 `fileConflict`（ASK/REPLACE/SKIP/REPLACE_ALL/SKIP_ALL/CANCEL）、`withdrawAlias`（ASK/KEEP/REMOVE/CANCEL）、`templateOverwrite`（ASK/CONFIRM/CANCEL）、`crossDriveQuantity`（ASK/ONE/HALF/MAX/EXACT/CANCEL，配合 `crossDriveQuantityExact=0`）、`crossDriveAlias`（ASK/KEEP/REMOVE/CANCEL；别名去留现由每盘 0 库存设置决定，这两项仅保留配置兼容，不再产生客户端保留/移除选择）、`crossDriveBatchCopy` / `crossDriveBatchTransfer`（ASK/CONFIRM/CANCEL）、`chipInit`（ASK/CONFIRM/CANCEL，CONFIRM 需同时给 `chipInitMode`=TAG/MOD/TAB/INITIAL 和 `chipInitAutoCategorization`=ON/OFF）。非 `ASK` 必须直接复用对应按钮的正常动作路径且不创建/闪现窗口，保留服务端票据与权威校验；取消不写入，部分接收保留源别名。非法/未加载/按钮组合不支持（如无保留按钮时的 KEEP、初始化模式为 ASK）回退 ASK。手动“初始化芯片”入口始终打开弹窗，不受自动策略影响。彻底删除/批量删除、清空回收站当前没有确认弹窗；路径规则草稿丢弃使用窗口内可取消的模态确认；属性、列、分组、筛选/模板选择/命名、文件夹选择属于编辑器/选择器，均不属于该配置。
- NeoForge 1.21.1 任务栏与设置窗口：任务栏固定五个 44×44 入口（开始菜单、资源管理器、路径规则、设置、AUI `theme-switcher` 皮肤按钮），左键保留各自功能；任意按钮右键拖动超过 4px 移动整组，拖动结束不弹右键菜单，未拖动的右键仍打开 Jump List。组位置夹在视口内并保存到 `config/informationera-client.toml` 根级 `taskbarX` / `taskbarBottom`，缩放后夹回；开始菜单、缩略图、Jump List 跟随按钮组。设置窗口必须映射真实配置：三个资源管理器布尔开关与全部 `[prompts]` 可编辑，支持校验、保存/取消/恢复默认；保存只能写白名单字段并 `SPEC.save()`，不得重写 `destinations`、`viewState`、`filterUsage`、`filterTemplates` 等机器字段；取消/关窗丢弃草稿，重开读真实值。服务端 `informationera-common.toml` 的 `[backpackIntegration] enabled` 只读：窗口不得提供修改控件，联机时不得显示本机 common 值冒充服务端状态，仅内置服务器可显示主机实际开关。任何 UI 行为必须按 AutoJS 后台模式验证，纯单元测试不能替代游戏内验证。
- NeoForge 1.21.1 跨盘真实转移：资源管理器跨盘复制/粘贴不是复制文件别名，而是真实移动库存。真正单个文件保留旧流程：复制用 ApricityUI t00-example 的 `.slider`（t01-ore 主题样式与 AUI 指针事件）选择数量，剪切/拖动处理源别名。多选（即使去重后仅一种物品）或任何文件夹（含后代、文件夹与文件混选）必须走一次整批预检 + 一次确认/取消，禁止逐项弹窗和滑条；复制以目标磁盘真实库存 `quantity > 0`（含组件）为已存在并跳过，缺失且源数量 > 0 的每种只转移 `ceil(n/2)`（1→1）；剪切/拖动请求全部数量，不因目标已有同类而跳过。服务端按源盘 + `ItemKey` 去重后权威枚举选中子树，重叠选择/别名/文件夹混选不得重复扣减；文件夹按相对目录链在目标复建。取消在确认前整批 0 写入；确认时重新校验两盘真实身份（卡 UUID 而非字面 `card`，精妙背包比较 contents UUID）、源文件/数量/别名指纹、源子树指纹、目标是否已有与容量。票据一次性、短时有效、每玩家单张，绑定源/目标磁盘与文件夹及每项快照；过期、换盘、移盘、重放、同真实储存身份、嵌套、无安全身份、回收站、陈旧子树必须拒绝且不写入。目标只能接收部分时只扣实际接收量、保留未转完的源别名，绝不递归删除剩余物品；批量上限固定为 64 个选择节点、128 种物品、4096 个枚举节点与 32 层深度，超出整批拒绝。同盘原有复制/移动/拖动语义不变。任何运行行为必须按 AutoJS 后台要求验证，纯单元测试不能替代游戏内验证。
- NeoForge 1.21.1 共享磁盘：服务端 SavedData `informationera_shares` 保存按真实储存绑定（储存卡 UUID / 稳定 `DiskId`）的 ACL 和所有者元数据，不得按玩家名或字面量 `card` 索引。授权主体为所有玩家、离线玩家 UUID 或原版 scoreboard 队伍（同行 OR），等级 NONE/READ/WRITE/MANAGE；从根到子逐层、每层从上到下最后命中覆盖，所有者始终 MANAGE 且不能被降级。接收者只能收到 `DiskProjection` 投影（不泄露祖先/兄弟/隐藏别名/回收站及其后代/隐藏物品种类），共享盘不暴露裸 `IItemHandler`，不进入自动归类/规则路由。所有读写、同盘移动、跨盘真实转移、子树操作、回收/恢复/取空别名确认票据都按真实节点路径和实时队伍重新校验；回收站后代按深层父链统一拒绝；只要存在可见可写别名即可取出同一份库存，隐藏/不可写别名取空时保留为 0，绝不删除或改写；无法安全清理时保守保留别名。储存卡共享用 `PlayerDiskStore.diskOfCard(UUID,...)` 保证所有者在离线/不在 `ServerPlayer` 列表时仍访问同一份库存；未实现 `PersistentItemDiskProvider` 的第三方盘离线时标记不可用，不得用快照或空盘冒充。实体转手时清空旧 ACL，新持有者不继承管理。资源管理器左侧主目录按“玩家 / 磁盘”组织：本机玩家节点只挂本地盘，每个共享所有者按 UUID 建立独立虚拟玩家节点并下挂其共享盘，盘名不重复所有者；虚拟玩家节点只能展开/折叠，不得作为导航、存取或路径规则目标，文件夹选择器只从真实盘根开始。共享窗口为独立编辑器和“共享给我”分组；公开写/管理需确认，保存按 revision 冲突保留草稿。每块真实磁盘另有“允许 0 库存物品”设置，默认开启，按卡 UUID/provider 稳定身份存于世界 `informationera_disk_settings`；开启时取空保留全部原文件别名（id/名称/路径/回收站不变，显示 0）并在再入库时合并恢复，关闭时仅保留隐藏/只读 ACL 红线别名。0 文件不是实物，不能跨盘转移，批量筛选忽略；来源盘实际设置决定取空策略，票据不保存旧策略。设置页只允许所有者或盘级 MANAGE，拒绝目录级管理、换卡、别的盘和客户端默认；关闭且存在 0 文件时必须显式提示。共享行为必须用 AutoJS 双身份测试世界验证，JUnit 不能替代游戏内验证。
- 不提交密钥、IDE 缓存、运行世界和构建输出。交付说明区分已验证、未验证和阻塞；不要将模板历史测试作为本项目的验证记录。
- 日常维护与迁移流程见 [维护指南](docs/MAINTENANCE_WORKFLOW.md)；版本/API 差异见 [迁移参考](docs/version-differences/README.md)。
