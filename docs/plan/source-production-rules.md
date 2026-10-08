# 源采集与合成规则提取

2026-10-08。基线 `9aaddd1af7f7423c4a60a9224c49289bed398eee`；沿用 [领域边界](../domain-notes.md) 的纯逻辑约定与 [ADR](../adr.md) 的内容域归属。此次只把已有算术从 MC 访问点抽出，让原入口和后续固定快照求值使用相同实现。真实游戏任务驱动、native 提交与权威接管分别验收。

## 输入、产物与验收

|任务|输入|输出|可观察验收|
|---|---|---|---|
|固定源规则|nodewood、minecraft_oak_log 两份当前资源，以及有效配置|[测试 manifest](../../src/test/resources/source-chain/manifest.json)|资源 SHA-256 相同；实际建筑/元素映射加载器得到 60 wood、1200 tick 与每件 8 wood|
|共用纯规则|已解析单位成本、数量、倍率、时长、速度、checkpoint|ProductionRules、ColonyIncome、ChannelTiming|原 ProductionEligibility/SynthesizeRecipe/ColonyActivation/BlockInteractExecutor 委托调用；纯类零 MC/NeoForge import|
|独立数值核验|资源不足/刚好/有余、批次舍入、折减、速度、恢复进度|SourceProductionRulesTest|整数/有理数 oracle 与实际规则结果一致；原 NodeGatherTaskFactory→BlueprintRegistry 编译参数一致|
|原生运行对照|实际 server ResourceManager、绑定 GlobalTask、真实工人和银行|由运行验证任务另行提供 reference trace|原任务链实际产出、保存恢复及容量先决均读回；本文件的纯规则测试不充当该证据|

## 已交付边界

- `content/production/ProductionRules` 计算整批各元素成本、资源不足列表和每件基础时长。`ProductionEligibility` 的发布/面板/执行前置成本与 `WandscapeBlockInteractExecutor` 的执行扣款/退款调用相同成本函数；仍由各原调用方读取当前配置。
- `content/colony/ColonyIncome` 持有原收益折减：正数收益乘系数四舍五入，结果最多原收益；系数大于等于 1 原样返回，非正数收益/系数返回 0。`ColonyActivation.scaleIncome` 委托它，采集原入口继续经 `ColonyActivation` 调用。
- `content/task/engine/ChannelTiming.effective(baseTicks, workSpeed)` 保留原 float 除法、向上取整与最低 1 tick；速度小于等于 1 保留基础时长。`resume(effectiveTicks, remainingTicks)` 仅在正数 checkpoint 时取两者最小值。执行器仍保存 epoch、remaining 并在完成时调用原副作用。
- `SynthesizeRecipe.calculateChannelTicks` 先读取有效 `BalanceValues`，再调用纯基础时长函数。JSON 加载器、MC 实体/殖民地解析、银行容量/扣入账/退款、任务通知及视觉运输保持原职责。
- 纯规则返回数值或需求列表，未维护可写世界副本、库存、时间账本或新持久协议。输入必须来自调用方同一固定版本的配方和有效配置；后续 adapter 负责读取版本、可表示数值范围、前置及提交。

manifest 固定两份实际资源及上游 source-chain manifest 的 hash；上游源 HEAD 为 `cba249863f0eb068d49c4d68330562dd64de41db`。测试通过现有 `BuildingConfigLoader.registerFromJson`、`ElementMappingLoader` + `WandscapeDataLoader.applyCategoryFrom`、`ProductionRecipeLoader` 解析，另外调用 `NodeGatherTaskFactory` 与 `BlueprintRegistry`。这验证了这些解析/编译入口，未读取真实 ResourceManager 的 pack precedence 或服务端当前 catalog。

基准子夹具明确无 founder、income=1、costMultiplier=1、workSpeed=1、ticksPerUnit=2、新作业、至少 7 件可用容量、非 restock。初始 6000 每元素赠送独立于采集；本算术夹具从 0 开始。60 wood 足够 7 个 oak_log，支出 56 余 4；第 8 个所需 64 不足。节点手动 harvests 倍增 amount，channel_ticks 保留节点值，这是原 `NodeGatherTaskFactory` 行为。采集先入银行再播放运输表现，规则提取没有创造飞行库存。

## 验证记录

Java 25、NeoForge 26.1.2.114、macOS ARM64。`./gradlew test --tests '*SourceProductionRulesTest'` 首轮 8 项通过，0 失败、0 跳过。含实际数据加载/请求编译、5 种成本倍率与 64 种批量的独立有理数对照、缺少元素键与顺序、不修改余额输入、0/半单位收益、运行时 BalanceValues 覆盖、可表示最大基础时长、速度与正/零/负 checkpoint 边界。随后 `./gradlew build` 成功：全仓 30 项测试、0 失败、0 跳过（本轮 8 项，已有 22 项）；首次编译保留 19 项既有弃用警告。日志 `/private/tmp/wandscape-source-rules-tests.log`、`/private/tmp/wandscape-source-rules-build.log`。

GPU、真实服务器生产任务、仓库容量冲突/退款、native 事务和无 MC 实体持续推进均不属于这 8 项通过的证明范围。运行代理另行验证原 TaskRequest→pool/scheduler 链，禁止用 unbound 执行器快捷调用替代它。

## 开放观察

以下是已执行的独立探针结果，未因本次有效输入域测试通过而关闭。探针源码与原始 JUnit XML/日志保存在 `/private/tmp/wandscape-source-rules-evidence/`；文件名为 `SourceBoundaryProbeTest.java`、`boundary-probes.xml`、`boundary-probes.log`。三项探针总计 3 失败、0 跳过；它们是已复现的源边界问题，未编入正常通过的 8 项测试。首次 unbound 探针缺少 `ColonyMember` 的 ComponentStore 注册，先报 `IllegalStateException`；补齐真实 `HashMapComponentStore` 后才复现下面的产品问题。

- ISSUE: 极大正数合成数量产生负时长。直接调用真实 `SynthesizeRecipe.calculateChannelTicks(Integer.MAX_VALUE)`，有效 ticksPerUnit=2，输出 `-2`。执行器对非正 channel 执行即时路径。该探针未在真实游戏中提交巨量生产，因此实际经济影响仍待单独验证。
- ISSUE: 极大单位成本乘批量后消失。源成本算法输入 unitCost=`Long.MAX_VALUE`、count=2、multiplier=1，long 乘法溢出使 `requiredElements` 返回 `{}`。本次提取保留原算术顺序；未来 adapter 在调用前必须限制可表示域，不能把该结果当作免费配方。探针没有修改任何实际 catalog 或库存。
- ISSUE: 未绑定全局任务的异步入口首 tick 空指针。真实 `World` 注册 `ColonyMember` store、创建带归属的 worker 后，用 `WandscapeBlockInteractExecutor.execute` 启动 gather（2 tick），返回未完成 future；第一轮 `tickAll` 抛 `NullPointerException: Cannot read field "channelRemainingTicks" because "task" is null`。未绑定路径允许 `taskId=-1`，随后仍直接访问 task。生产 reference 应验证正常绑定链；该未绑定分支仍开放。
