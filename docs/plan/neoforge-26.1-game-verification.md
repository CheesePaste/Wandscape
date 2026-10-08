# NeoForge 26.1.2 实际游戏验证

状态：实施中。运行夹具属于显式 `-PwandscapeSmoke` profile；`src/smoke` 不进入 main jar。完整构建、纯算法测试由迁移主检查点独立执行。

## 输入、步骤与证据

输入是当前主源码、测试模组源码、Java 25、NeoForge 26.1.2.114 与固定世界种子 2612。`scripts/run-neoforge-26.1-smoke.sh` 创建唯一 runId，默认顺序运行以下三次真实客户端。每次进程受外部 420 秒超时保护；客户端状态机另外有 240 秒运行超时。

| 步骤 | 实际操作 | 输出和可观察验收 |
|---|---|---|
| negative | 到达真实标题界面，从 GPU 回读截图，主动触发失败断言 | `result.json` 为 FAIL，精确失败为 intentional negative control；运行器辨认这次受控失败。其他失败或缺少结果均中止后续步骤 |
| create | 在隔离目录创建平坦世界；服务端线程写入殖民地、仓库与扫描仪，生成实际 NPC；保存；客户端同步世界后捕获世界和预览截图 | 新银行为 0；直接银行事务 60−56=4 木元素及 7 原木；物品容量使用量为 7；服务端与客户端均读到扫描仪；PIP 与异步缓存各自产生可见像素 |
| reload | 以新进程打开上步已落盘世界，不重新注入资源 | 原点、4 木元素、7 原木和扫描仪实体仍存在；再次捕获世界与预览 |

输出在 `build/smoke-evidence/<runId>/`：源文件 SHA-256、Git 检查点、逐断言实际值、进程退出码、截图、游戏日志、世界保存文件和全产物 SHA-256。每次结果使用临时文件写完再替换；缺文件、错误 runId、超时、非零进程退出或失败断言均拒绝通过。受控失败只在 negative 模式被接受。

## 验证边界

无显示器时可执行专服：将 `WANDSCAPE_SMOKE_EULA` 指向用户已接受的现有 `eula.txt`，运行 `bash scripts/run-neoforge-26.1-smoke.sh --server`。脚本校验并复制既有许可状态，不代签；服务器仅监听 `127.0.0.1` 的系统分配端口。专服同样运行 negative/create/reload 三个独立 JVM，先保持测试区块加载 40 tick，再验证银行、殖民地、扫描仪和 NPC 的落盘重载；额外直接查询已加载的指南书/扫描仪配方与 full_house 进度。

初始 create/reload 夹具覆盖客户端/单人服务端、仓库持久化和 GPU 预览；实际执行状态见运行记录。直接调用银行的方法用于隔离存储迁移，该场景不覆盖 TaskRequest→调度器→NPC 采集/合成链；`60−56=4` 不是 S0 端到端任务证据。预览像素断言证明两个真实渲染路径产生图像，视觉正确性仍结合保存截图核对。专用服务器、联网菜单交互、完整物品颜色语义、世界覆盖层、NPC 动画与皮肤、兼容模组矩阵分别需要额外场景。

## 运行记录

- 2026-10-08，runId `20261008T062338Z-f44395f8`：smoke 源码编译成功，真实客户端启动在 FML 早期窗口失败，`glfwGetPrimaryMonitor failed`；尚未执行测试模组。CUA 独立返回 Mac 已锁屏且自动解锁不可用，`system_profiler SPDisplaysDataType` 仅列 GPU。原始日志保存在该 runId 的 `negative/process.log`；缺少结果被运行器拒绝，受控负例、世界和 GPU 场景均未验证。

<!-- ISSUE: 真实客户端在当前锁屏/无主显示器环境无法创建FML早期窗口，见运行20261008T062338Z-f44395f8。实际环境恢复后重跑，保持GPU功能未验证。 -->

- 2026-10-08，专服 runId `20261008T063054Z-e458a8d8`：negative 在实际世界 20 tick 主动断言失败，运行器精确识别；create 的银行/扫描仪读回断言通过，随后 NPC 添加成功却立即查询为空，整轮按失败处理且未执行 reload。夹具在未保证区块实体可见性前查询，下一轮将先保持测试区块加载并等待实际 tick，再重查同一断言。

<!-- ISSUE resolved 2026-10-08: 专服运行曾真实报guide_book配方codec、building_scanner旧ingredient对象格式、full_house未知minecraft:bed物品。9aaddd1a修复；运行20261008T063547Z-8ee64eb2由真实RecipeManager/ServerAdvancementManager读回三项且全三阶段无资源加载ERROR，已验证。原始失败日志20261008T063054Z-e458a8d8/create/process.log:78-80。 -->
<!-- ISSUE resolved 2026-10-08: OnlyInWarningsHandler曾对ColonyAmbientSystem发出ERROR。9aaddd1a移除失效注解并保留客户端装配边界；运行20261008T063547Z-8ee64eb2三个独立专服JVM无该错误且实际运行完成，已验证。 -->

- 2026-10-08，专服 runId `20261008T063233Z-4c9fc897`：受控负例识别通过；create 14 个断言通过；新 JVM reload 9 个断言通过。读取到世界时间 80、殖民地原点 `(3,-60,3)`、4 木元素、7 原木、物品容量使用 7/50000、扫描仪方块实体、同 UUID NPC 和游客开关 false。此次保持 `(0,0)` 区块加载并等待 40 tick，前次 NPC 查询时序问题已验证解决。源检查点 `1e51d60b` 加本夹具未提交增量，完整增量 SHA 在 inputs.json；主资源加载错误仍独立开放，随后补充资源管理器直接查询断言。

- 2026-10-08，专服 runId `20261008T063438Z-7f642800`：新增实际配方管理器查询，得到 `guide_book=missing` 并失败；Gradle 正常退出也被 runner 拒绝。这轮补齐编译后 class/resource/目标 Minecraft jar 哈希，进一步证明产物链和进程返回 0 不会替代实际断言。

- 2026-10-08，专服 runId `20261008T063547Z-8ee64eb2`：源基线 `25f53252`（含主修复 `9aaddd1a`）加夹具增量。negative 精确识别 1 个预期失败，create 17 个通过，reload 12 个通过；三份进程日志 ERROR=0，OnlyInWarningsHandler=0。已验证两配方确实加载，full_house 确实加载且有 display。`inputs.json` SHA-256 为 `d44b4881a9e83314fdedb346e4c4dc69dfbee78359110d52095dcca5658757c9`；`compiled-artifacts.json` 为 `8287a90cbbd4d7b7260fe5eb306b23b6434122d278241f356dab1b356f2813a8`；`artifacts.json` 为 `3c54b56171536ea14aa21d7bbf3bd1f82812b164a8e23a18187ebc893e42e39d`。产物保存在 `/private/tmp/wandscape-26.1-smoke/build/smoke-evidence/` 对应 runId 下。

- 最终 `compileSmokeJava jar` 成功；检查 `build/libs/wandscape-2.0.12.jar` 中无 smoke 类，主 TOML 中无测试 mod ID。客户端 GPU 路径仅编译通过；锁屏阻塞仍开放。截图断言基于同帧背景采样和区域颜色多样性，避免把空白纯色目标当作建筑内容。

## S5 真实绑定工人采集的最小场景

状态：真实专服执行通过。输入采用真实 `nodewood` 配置的 `node:gather`、60 木元素、1200 tick，不缩短引导时间。与上方银行直接写入场景分开记录。运行命令为 `WANDSCAPE_SMOKE_EULA=<已有接受记录> bash scripts/run-neoforge-26.1-smoke.sh --server gather`。

1. 在临时专服中保持测试区块加载，调用 `ColonyApiImpl.createColony(origin, null)` 创建已注册且无创始人的真实小镇。无创始人按现有 `ColonyActivation` 规则为满收益；银行起始必须读到 0，避免 `EnqueueHelper` 初始元素赠送污染。
2. 创建真实 `WandscapeNpc`，在入世界前设定该 `colonyId`、`WORK_SPEED=1`，放在采集任务立足点的现有 5 格水平范围内。断言入世界后 `EntityComponentBridge` 的 NPC UUID→ECS ID→worker 双向绑定、`ColonyMember` 与存活状态一致。关闭该夹具实体的原版随机 AI，保留正常 ECS 调度与执行；本场景隔离导航算法。
3. 通过 `NodeGatherTaskFactory.buildWorkItem` 取得实际配置参数，构造 `TaskRequest`，调用现有 `world.taskPool.addTask`。之后仅观察正常 `Wandscape.onServerTick`→`TaskRuntime.tick`，由 `SchedulerSystem` 分配、`TaskExecutionSystem` 绑定任务、真实 `WandscapeBlockInteractExecutor` 完成采集。
4. 每 tick 记录实际 `taskId`、`assignedNpcId`、工人 `globalTaskId`、`channelEpoch`、剩余 tick 和银行余额。验收需要见到同一工人真实绑定、引导倒计时、完成前余额 0、完成后恰为 60、后续 20 tick 保持 60；运行超过允许 tick 或出现解绑、异常余额即失败并退出。

此入口使用生产系统唯一任务池和真实 worker/executor，不直接调用 `assignLight`、`execute` 或 `tickAll`。它验证 TaskRequest 边界后的真实执行，尚未覆盖节点建筑实际放置、BuildingApi 队列、玩家网络权限与完整 S0 建筑链。源链位置为 `content/building/internal/NodeGatherTaskFactory.java`、`content/task/engine/pool/TaskRequest.java`、`content/task/scheduler/SchedulerSystem.java`、`content/task/scheduler/TaskExecutionSystem.java`、`content/task/runtime/TaskRuntime.java` 和 `content/task/boundary/WandscapeBlockInteractExecutor.java`。

已执行两轮：

- `20261008T065056Z-5c769a56`：规则提取前的主实现，22 断言通过，1241 行实际 tick trace。发布 tick 40、首次观察引导 epoch 为正的 tick 60、完成 tick 1260、持续观察至 tick 1280。独立脚本重算确认 1199→1 的完整递减序列，同一 task/worker 全程绑定，完成前 wood=0、完成后 wood=60。
- `20261008T065421Z-11e2c1a7`：整合共享规则 `58e6f147`（本工作树 `461eed8a`）后复验，24 断言通过，得到相同真实 tick 边界与余额。显式记录 arrival fixture：真实 NPC `(1.5,-60,3.5)`，ECS 网格 `(1,-60,3)`，任务站位 `(1,-59,3)`，水平距离平方 0；原版随机 AI 禁用，ECS 调度保持正常，收入乘数实际为 1。初始到达是夹具前置，尚未验证导航过程。该轮日志 ERROR=0。

运行后把原始产物复制到 DreamLand 的 `.aidesk/tmp/wandscape-26.1/game-verification/<runId>/` 持久保存。初始保存/重载轮 146 个产物哈希均一致；两轮 S5 的逐 tick 独立审计与源码核对也保存在对应目录。`gather-trace.jsonl` 在每个真实服务端 tick 查询任务、执行器和银行后写出，超时/断言失败同样保留已写入行。首次引导 tick 来自实际 epoch 变化；完成耗时与配置对照，避免把任务发布时刻当作引导开始。

## S5 真实采集后连续合成

状态：真实专服执行通过。运行 `--server gather-synthesize`：沿用同一真实工人和 1200 tick 采集所得 60 木元素，按真实建筑配置放置 `workstation1` 与 `warehouse1` 的方块/NBT，物理完整性检查后登记建筑。夹具准备不经过初始赠送入口，直接读回 `isSeeded=false`；仓库容量来自实际已登记 storage 数量和当前配置。到达工作站是显式夹具前置，后续通过 `production:synthesize` 的 `TaskRequest` 发布 7 原木请求，保留正常任务池、调度和引导执行。银行事件观察器记录事件顺序并独立读回余额；成功路径的退款次数为 0，失败退款分支单独保持未验证。

- `20261008T070921Z-764940b0`：真实采集 24 个断言通过，余额为 60；物理 `workstation1` 断言失败，合成尚未提交。三个不匹配坐标 `(3,1,3)`、`(3,2,3)`、`(3,3,3)` 的资源 palette 为 `minecraft:chain`，目标版本实际注册 `minecraft:iron_chain`。`WandscapeBlockOps` 对缺失 ID 返回 null 并跳过放置，未产生 ERROR 日志，实际方块完整性读回捕捉了问题。runner 在进程退出 0 时仍拒绝 FAIL 结果。原始证据、源输入与编译产物哈希已核对并持久保存。

<!-- ISSUE resolved 2026-10-08: 26.1.2真实工位三处缺失，旧minecraft:chain失效，首轮20261008T070921Z-764940b0捕捉。81e5b81d迁移17个建筑资源及元素映射后，20261008T071936Z-8e1f2858的真实workstation1放置与20tick后完整性均通过，67建筑的全部1987种方块规格ID/属性检查通过。 -->

- `20261008T071936Z-8e1f2858`：源基线 `418ea925`（本树包含主资源修复 `81e5b81d` 与生产边界修复 `1c28305a`）加本场景增量。真实专服 56 个断言通过，ERROR=0，进程退出 0，runner 接受。真实 Registry 检查 67 个已加载建筑的 1987 种唯一方块规格，缺失 ID 和无效属性均为 0。`workstation1` 与 `warehouse1` 通过实际方块完整性校验；storage 登记数 1，实际容量 50000，原木占用 7，剩余 49993。

| 实际事件 | 世界 tick | 独立状态读回 |
|---|---:|---|
| 采集任务发布 | 40 | 银行 wood=0；任务等待分配 |
| 采集首次观察到引导 | 60 | 同一真实 NPC/ECS 双向绑定，epoch=1 |
| 采集完成 | 1260 | wood=60；1199→1 完整递减样本，继续观察至 1280 |
| 合成任务发布 | 1300 | wood=60、oak=0；实际成本56、实际引导14；初始赠送未触发 |
| 合成首次观察到引导 | 1320 | 同一工人绑定新 taskId=2，epoch=1；13→1完整递减样本 |
| 合成完成，事件0 | 1334 | wood扣56；同步独立读回wood=4、oak=0 |
| 合成完成，事件1 | 1334 | oak入仓7；同步独立读回wood=4、oak=7 |
| 完成后稳定观察 | 1354 | wood=4、oak=7、容量使用7；事件总数仍为2 |

采集原始 trace 为 1241 行，合成原始 trace 为 55 行，银行事件 trace 为 2 行。成功轮没有发生退款事件；容量竞争导致提交失败后的退款分支尚未运行，保留为未验证。元素未在引导开始时扣除，两次 mutation 都出现在实际完成 tick，这是本轮观察到的原始语义。合成到达夹具的 worker 网格为 `(14,-60,0)`、任务站位为 `(14,-59,0)`；物理建筑由夹具放置并登记，施工任务、导航和玩家网络权限仍在范围外。整个 gather-synthesize 场景没有手工扣款或产物入账。

该成功轮的 76 个原始产物在持久副本中全部复核一致；2701 个源输入和 2996 个编译产物哈希均匹配，运行期间源内容未变化。独立脚本从逐 tick 行重新推导两段引导边界、递减序列、同一工人绑定、余额变化、容量和事件顺序，结果保存在 DreamLand `.aidesk/tmp/wandscape-26.1/game-verification/20261008T071936Z-8e1f2858/persistence-and-trace-audit.json`。`inputs.json` SHA-256为 `9cff0a18502d766c41fb7397ca926bc31f6ad1e9c0a6d7513dee70e23944029b`，`compiled-artifacts.json`为 `f52935608cd28ad17ce423ddce51d1b7653958f60bb23243511963e3c39f0738`，`artifacts.json`为 `5c52a256e326bb414424a5efc4fe83d327138b62a01759f988a4ca75e8ce5148`。
