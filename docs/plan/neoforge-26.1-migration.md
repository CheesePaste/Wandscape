# NeoForge 26.1 迁移活清单

> 创建日期：2026-10-08 | 分支：`26.1` | 基线：`cba249863f0eb068d49c4d68330562dd64de41db`
> 状态：实施中。按 DreamLand 当前规划逐步稳定基础模组；本清单记录 Wandscape 的迁移差量，沿用 `com.wsteam.wandscape` 与 13 个业务功能域。

## 一、确定的目标

| 项 | 目标 | 证据 |
|---|---|---|
| Minecraft | 26.1.2 | NeoForge moddev config 的 `neoform:26.1.2-1` |
| NeoForge | 26.1.2.114 | 2026-10-08 官方 Maven 元数据中 26.1 系列最新稳定版本 |
| Java | 25 | 26.1 工具链；本地使用 Zulu 25 |
| Gradle | 9.2.1 | 仓库 wrapper；支持 Java 25 |
| FML | 11.0.15 | NeoForge 26.1.2.114 moddev config 的 loader 依赖 |

官方来源：[NeoForge Maven metadata](https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml)、[26.1.2.114 moddev config](https://maven.neoforged.net/releases/net/neoforged/neoforge/26.1.2.114/neoforge-26.1.2.114-moddev-config.json)。旧考察 [neoforge-26-upgrade-survey.md](../neoforge-26-upgrade-survey.md) 属迁移线索，API 名称和数据资源兼容性均以目标版本源码与运行结果复核。

## 二、工作结构与验收

| 工作 | 输入 | 输出 | 可观察验收 |
|---|---|---|---|
| 工具链与第三方版本 | 现有构建、官方制品元数据 | 固定目标版本、可选集成兼容矩阵 | 全量编译到达 Java API 检查，避免旧 MC 依赖混入运行路径 |
| API 迁移 | 695 个 Java 文件与目标源码 | 保留业务域的 API 适配 | 完整 `compileJava` / `build` 通过；核心源码全部参与编译 |
| 数据与运行 | 原有内容资源、隔离世界 | 可加载资源和可重复 smoke 步骤 | 客户端/服务器启动、创建小镇、工作者任务、保存重载记录 |
| DreamLand 基础链 | DreamLand 当前规划、已迁移基础模组 | 渐进的功能与架构增量 | 每项具备独立行为证据；避免把设计愿景写成已交付事实 |

## 三、验证记录

目标平台可选依赖已核对：JEI `mezz.jei:jei-26.1.2-neoforge-api:29.43.0.107`、Curios `top.theillusivec4.curios:curios-neoforge:15.0.0+26.1.2`、Patchouli `vazkii.patchouli:patchouli-neoforge:26.1-94:api`。坐标及制品来自各项目官方 Maven，均已成功解析。JEI 完整运行包还要求 MezzConfig。Iron's Spells、Goety、Touhou Little Maid 在 Modrinth 官方发布数据中没有 26.1.2 NeoForge 版本，已隔离旧兼容实现并移出编译依赖，详见 [unsupported-26.1-integrations.md](unsupported-26.1-integrations.md)；其余主功能继续保留。

统一命令前缀：`JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-25.jdk/Contents/Home ./gradlew`。

| 日期 | 命令/检查 | 结果 | 覆盖与未覆盖 |
|---|---|---|---|
| 2026-10-08 | `compileJava --console=plain`，首次启动 | 环境失败 1 次：受限执行无法创建全局 Gradle wrapper 锁目录 | 尚未进入 Java 编译；获准使用本机 Gradle 缓存后继续 |
| 2026-10-08 | 同命令授权重跑 | 100 个编译错误（默认上限）、4 个警告 | 完成目标 Minecraft 源码生成；未通过 Java 编译 |
| 2026-10-08 | `compileJava -PmigrationDiagnostics --console=plain` | 2343 个编译错误、4 个警告 | 已迁移 Identifier（513 处）、EntitySpawnReason（12 处）、ContainerInput（5 处）；暴露存档、GUI、渲染、实体等实际 API 差异 |
| 2026-10-08 | 同命令，存档与依赖适配后 | 1678 个编译错误、22 个警告 | 15 类 SavedData 接入带世界注册表上下文的 SavedDataType；NBT 读取保留此前默认值语义、UUID 使用原版 Codec |
| 2026-10-08 | 同命令，实体 ValueIO 与常规服务端 API 适配后 | 1509 个编译错误、22 个警告 | 实体与扫描器接入 ValueInput/ValueOutput；仍有客户端、渲染、NPC 生命周期和可选集成未迁移 |

| 2026-10-08 | 同命令，服务端 API 与 GUI 第一批合并后 | 342 个编译错误、22 个警告 | 当前核心服务端文件无错误；剩余错误属于 3D 渲染、两处建筑预览、WandscapeClient 渲染注册及 Curios 槽位接口。全量构建仍未通过 |

| 2026-10-08 | 同命令，Curios 永久槽位迁移与物品定义整合后 | 338 个编译错误、19 个警告 | 剩余错误位于客户端渲染/建筑预览；核心服务端与活动兼容服务端包无错误。完整构建与游戏启动仍未执行成功 |

26.1 的 SavedData 文件位置由命名空间标识符决定，本分支把模组存档放入 `wandscape` 命名空间。当前迁移验收使用全新隔离世界；1.21.1 世界文件搬迁与跨版本完整升级尚未承诺、尚未验证。NBT 字段的默认读取值沿用原有行为，属于 API 适配，并未增加旧格式推断分支。


注册现在为物品、方块与实体绑定注册表键；NPC 保存/恢复、权限、袭击位置属性、扫描器数据包 metadata 和配方静态显示接口均按 26.1.2 源码迁移。睡眠快进在服务器 tick 后观察真实时钟差，因原版时钟在睡眠事件之前已推进，不重复扣减游戏 tick。扫描/戒指使用带路径错误报告的 ValueIO 边界，保存失败时保留实体或原槽位。

## 四、观察与待核对项

<!-- ISSUE: 首次构建因全局 Gradle 缓存写入权限失败；证据为 wrapper 的 Could not create parent directory for lock file。2026-10-08 经执行器授权后，同一 wrapper 成功生成目标源码并执行 compileJava，环境问题已验证恢复。 -->

<!-- ISSUE: 目标全量编译存在2343个API不兼容错误。证据：2026-10-08 compileJava -PmigrationDiagnostics 的编译诊断。当前处于逐域迁移阶段，保持核心源码参与编译。 -->

- 三个尚无 26.1.2 发布的可选集成保留源码并明确标为未支持；JEI、Curios 与 Patchouli 的目标接口迁移继续进行。
- 全量 Java 编译与游戏运行尚未完成。独立时钟单元测试与资源引用检查已通过；迁移分支尚未达到可发布状态。

## 五、资源与独立验证

28 个注册物品已具备 `assets/wandscape/items` 定义；三种指南针保留共 99 个原角度阈值并接到 `wandscape:colony_compass`。法杖、四种权杖与全能权杖的 tint source 对接客户端注册。26.1 已移除通用 spawn egg 模板，三种刷怪蛋保留原颜色，使用本地两层纹理模型。两张遮罩直接取自原来使用的 Minecraft 1.21.1 官方 client 制品（SHA-256 `499f6897d1837516680f3114072d8106e11c9adcd933fe5cf051b551089b0c99`）；没有重画或重编码。路径是 `textures/item/spawn_egg_base.png` 和 `spawn_egg_overlay.png`。

2026-10-08 独立验证：

- `SleepTimeAdvanceTest` 使用 Java 25 / JUnit Jupiter 5.10.0 单独编译执行：6 通过、0 失败、0 跳过。覆盖普通跳时、取消、改写醒来时间、倒退、重复事件与负时钟。完整 `test` 仍须等待全量主源码编译。
- `scripts/validate_26_1_item_resources.py <26.1.2 客户端解包 assets 目录>`：28 个注册物品、132 个可达模型、99 个指南针阈值通过，缺失模型/纹理 0。脚本验证静态资源引用与注册表定义覆盖，GPU效果尚未验证。

<!-- ISSUE: BuildingPreviewGifCache 原 projectedFootprint 返回半幅，但 scaleForBuilding 使用 RES*0.78/maxProj，完整投影占1.56RES，造成边界裁剪。GUI迁移代理已定位并修正为 RES*0.78/(2*maxProj)，待整合数值证据与真实GPU画面验证后关闭。 -->

### 真实专服资源装载观察（2026-10-08）

<!-- ISSUE: 26.1.2专服实际启动时，guide_book与building_scanner配方因1.21 Ingredient对象语法加载失败；full_house advancement因minecraft:bed不存在加载失败。证据为隔离server run 20261008T063054Z-e458a8d8的SimpleJsonResourceReloadListener错误，导致这两配方/进度未进入实际注册表。当前按目标Ingredient.CODEC改为字符串物品引用，进度图标选现存white_bed；等待实际注册表读回验收。 -->

<!-- ISSUE: 同一专服运行由OnlyInWarningsHandler报告ColonyAmbientSystem仍使用已无成员剥离语义的@OnlyIn，模组加载产生一项warning。其所有调用方已限定于Dist.CLIENT的WandscapeClient及其客户端payload回调。移除失效注解，客户端边界继续由入口隔离；等待专服真实装载复核。 -->

## 铁链 registry key 的真实建造修复

<!-- ISSUE: 2026-10-08 gather-synthesize 真服runId20261008T070921Z-764940b0在workstation1物理完整性检查失败，三个位置因旧minecraft:chain未解析而保持空气。WandscapeBlockOps.setBlock静默跳过resolveBlockState返回null，构建通过未发现此资源问题。 -->

26.1.2当前Blocks源码注册 `iron_chain`；已将所有建筑JSON中的完整旧铁链key（含blockstate语法）及其元素映射改为 `minecraft:iron_chain`，保留原78metal成本。chainmail装备不受影响。保留元素映射文件名以稳定资源路径；内容引用使用新registry key。真实重跑20261008T071936Z-8e1f2858已通过56断言，workstation1/warehouse1物理完整性、67建筑1987种方块规格实际注册表检查均通过；同一worker自然完成采集和合成。该资源问题已验证解决；完整trace见[游戏验证](./neoforge-26.1-game-verification.md)。


<!-- ISSUE: DL-GATE-10，2026-10-09 观察到lang_src/content/key.json仍使用key.categories.wandscape，而26.1客户端分类标签和现有中英文资源已经使用key.category.wandscape.wandscape。真实gen_lang.py --check在修前列出两份资源漂移警告，且exit0不能作为一致证明。Resolution 2026-10-09：仅修正语言源键名；修后漂移警告消失，独立逐值比较全部2278键×2语言与66份源文件完全一致。修复避免下次生成时恢复旧键，不含DL专用文案。 -->
