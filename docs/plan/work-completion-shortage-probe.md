# 工作完成时材料不足的真实源行为探针

状态：完成（2026-10-08）。基线 `34ff3c62dbe099fa61d6cfa4c289d9bf2244d28e`；独立分支 `codex/work-recovery-probes`。仅增加显式 smoke 场景和记录，生产规则、正式存档及已有 rules JAR 保持冻结。

沿用 [26.1 游戏验证](neoforge-26.1-game-verification.md) 的实际采集和合成夹具，调查完成重验不足后是否保留工作进度。现有源码 `WandscapeBlockInteractExecutor.tickAll` 在计时结束时先把 `channelRemainingTicks` 设为 -1，再完成异步动作；后续 `executeSynthesize` 重验材料，短缺路径进入 `GlobalTaskPool.markAwaitingResources`。本轮真实游戏 trace 与这段源码路径一致，结果如下。

|任务|输入|输出|可观察验收|
|---|---|---|---|
|隔离场景|原 smoke profile、已有接受的本机 EULA、loopback 临时专服|新 world 和唯一 runId|正式存档不参与；记录EULA源hash；自动退出|
|真实前置|同worker自然采集得到60木，配置真实方块/NBT工位和warehouse，显式到达fixture|7oak/56木/14tick的 TaskRequest|实际任务池与scheduler绑定；初始6000赠送未触发；物品容量独立读回|
|完成竞争|首次channel中段调用真实银行consumeElement移走56木|逐tick状态和带origin的银行事件|完成前余额4、产物0；观察等待状态、remaining、step、绑定变化；不直接调用executor或改任务状态|
|资源恢复|观察短缺等待至少40tick后以真实银行addElement补回56木|自然唤醒、重新绑定与完成trace|记录第二次channel时长和唯一生产扣款/产物；观察不足等待期间及完成后20tick状态|
|独立证据|冻结源码、编译输出和运行依赖；保存后的银行NBT|JSONL、结果、独立NBT读回及SHA清单|最终余额/库存与事件账相符；明确该源路径没有CC/DLC耐久receipt；实际失败保留证据|

控制干预的 -56/+56 是外部竞争与补货fixture，单独标记，不冒充合成消费或采集收益。银行加回不直接唤醒任务，由原有 `ResourceSupplySystem` 心跳及scheduler处理。真实建筑由夹具放置并验完整性，施工任务、导航、玩家权限、客户端GPU和跨进程CC事务不在本次范围。

定量验收：真实服务端执行到明确终态，逐tick记录不缺行，发生的生产资源变动只有一次扣56木和一次入7oak；保存NBT独立读回与实际事件账一致；运行前后源码及编译工件hash一致。第二次工作是否完整重跑是调查输出，避免预先以推测策略判失败。异常若确有代价按本仓 `docs/plan` 的 `ISSUE` 约定记录，源预期策略本身不自动归类为bug。

<!-- ISSUE resolved 2026-10-08: 首轮20261008T090343Z-f50e59d4的freezeSmokeInputs在执行期读取rootProject，触发Gradle configuration-cache拒绝；主/探针源码编译通过，但游戏尚未启动。原始negative/prepare.log保留。临时runtime清单检查改以--no-configuration-cache执行；20261008T091658Z-3f77c6d0两次准备和真实游戏均执行成功。 -->

运行脚本在本仓按非可执行文件保存，入口使用 `bash scripts/run-neoforge-26.1-smoke.sh --server gather-synthesize-shortage`。

<!-- ISSUE resolved 2026-10-08: 20261008T090449Z-a97506d7真实场景123断言通过且class/resource/patched MC冻结，但独立审计发现runSmokeServer.classpath在执行前为空，外部运行JAR未覆盖。ModDev RunGameTask.exec实际把classpathProvider加入classpath；改从该provider采集，并拒绝零JAR/失效路径。20261008T091658Z-3f77c6d0在启动前获得104个运行JAR，每阶段3113工件前后hash一致；独立审计再次重算最终运行工件hash。原run保留为行为观察与覆盖缺口证据。 -->


实际结果：`20261008T091658Z-3f77c6d0`（NeoForge 26.1.2.114）。先执行受控负例，游戏报告预期 FAIL、专服正常退出，runner正确识别；随后真实场景123个断言全部通过，0失败、0跳过。源代码2701文件运行前后不变，编译输出3006文件有SHA清单；每阶段104个运行JAR、合计3113运行工件在启动前冻结并在结束后复核。独立审计重算最终阶段工件、源码和编译输出hash，解析gzip二进制NBT，不依赖游戏日志的余额结论。

|实际 tick / worldTime|观测|
|---|---|
|60 → 1260|自然完成1200tick采集，收益60木；1280仍为60，未触发6000赠送|
|1300 → 1320|发布7oak合成；scheduler绑定同一真实工人，epoch=1|
|1327|读条中段外部真实消费56，银行60→4，产物0；remaining=7|
|1334|首次14tick结束重验短缺；AWAITING_RESOURCES、remaining=-1、step=0/1，任务与工人绑定均清空，executor IDLE且无pendingFuture|
|1374|等待40tick后外部补回56，余额60；仍由原心跳检查资源|
|1400 → 1420|原ResourceSupplySystem唤醒为PENDING_ASSIGN；scheduler再次绑定同一工人，epoch=2|
|1434|第二次完整14tick结束；仅此tick出现生产-56木、+7oak，按此顺序；COMPLETED、step=1/1，绑定清空|
|1454及保存后|20tick结果稳定；独立NBT为WOOD=4、minecraft:oak_log=7，seeded为空；仓库实际容量50000，使用7|

原始trace有1241行采集、155行合成、4行银行变动；采样tick连续，tick等于worldTime。外部消费/补货各一次，生产扣款/产出各一次，退款为0。`scripts/verify-shortage-evidence.py <run-directory>` 独立验证这些原始事件与保存NBT的对应关系。银行文件SHA256为`bc5cac0007c6b317b8b6dc997208a4e2c8bf31d945cc6afcbb491d4be4bc7e0d`。冻结的原工作树rules JAR仍为`d7dcb7e27b726360d50430d8daf77c226eede060ec6190850a0156daf61ba402`。

观测边界：Wandscape源路径只标记GlobalTask完成并保存银行NBT，没有创建CompCore/DLC耐久command receipt。本次完成重验不足丢弃已完成读条进度，恢复后完整重跑；这是源行为记录，不把它自动认定为bug，也不外推为中途暂停/取消、工位失效、容量退款或导航策略。

完整`./gradlew build`通过；39项JUnit报告为0失败、0错误、0跳过，但`:test FROM-CACHE`，这里明确记为缓存验证，真实新增执行证据来自两次专服场景。纯smoke变化没有修改生产规则或持久化格式；完成代码/证据/文档对照review。独立探针操作入口和输出契约在本记录中保存，不向尚无.aidesk的W仓引入新文档体系。

原始证据在本工作树`build/smoke-evidence/<run-id>/`。持久副本保存在DreamLand主仓`.aidesk/tmp/wandscape-26.1/game-verification/20261008T091658Z-3f77c6d0/`，包含原始JSONL、世界NBT、每阶段工件hash、独立审计、源与编译输出快照及失败尝试。按此runId的外层manifest核验副本，避免把复制后路径当成新的游戏运行。


入口边界补充（2026-10-08，源码复核）：本run在`SynthesizeScenario.java:137`调用`world.taskPool.addTask(new TaskRequest(...))`，没有`buildingId`/`isBuildingHead`或BuildingTaskPool队头归属。物理工位与仓库是真实夹具，但这不是玩家GUI的完整建筑队列路径。因此同taskId等待、epoch=2和恢复step的实际结果只归于这条无building-head入口。

常规建筑队列的源码分支不同：`BuildingTaskSource.java:82–94`识别生产队头的元素/容量短缺，先把同配方参数包装成WorkItem重新enqueue，再cancel旧head并推进建筑队列；`:160–181`后续按资源资格重新发布，`GlobalTaskPool.addTaskFromBuilding`为新任务写入building归属。旧task进入COMPLETED但不发TaskCompleted事件，新的task获得新identity；旧remaining已经-1，重新生成的task没有正checkpoint，故源码推导为完整channel重做。此建筑队列生命周期尚未在本run实际验证。DreamLand后续可以采纳完整重做政策，但应独立定义自己的action identity与receipt边界，不把本run冒充全部GUI流程。

本次补充只读源范围及SHA256（生产源与34ff3c62基线相同）：

- `src/main/java/com/wsteam/wandscape/content/building/source/BuildingTaskSource.java`，范围82–94、160–181、350–369，`ed76a35d0fa30913a2c2e40506b09c32963e8fd4a6d157d3fed3c4fd2cbfd126`。

- `src/main/java/com/wsteam/wandscape/content/task/engine/pool/GlobalTaskPool.java`，范围171–179、300–327，`366a94ebaf321b4160e0b17e9066ac1ae099315094eee6c32bef6b8803b4ff32`。

- `src/main/java/com/wsteam/wandscape/content/task/boundary/WandscapeBlockInteractExecutor.java`，范围160–176、231–253，`f4984e4e38061983472a3cd0c3ec0d455f11a101e4854a5c9fe35c8e5bb7de57`。

- `src/smoke/java/com/wsteam/wandscape/smoke/SynthesizeScenario.java`，范围113–144，`6ee53e6e5846beec319932aeb3405593eac47998c7bd1175948becd0ee0a4511`。
