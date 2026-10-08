# 建筑队列的移动、中断和工位控制探针

状态：完成（2026-10-08）。基线b0b97dc7，独立codex/work-control-probes；仅smoke、运行器和证据工具，不修改生产规则。

|阶段|输入与明确控制|输出与可观察验收|
|---|---|---|
|前置|真实注册工位/仓库、正常AI工人、显式银行fixture 224木，无初始赠送|实际BuildingApi.enqueueWork→建筑发布→BuildingTaskPool队头→scheduler；记录bid/head及真实绑定|
|正常导航与移远|同高度平地、XZ距离超过5，实际导航；读条中段setPos外部移远|导航future与真实位移已发生；仅描述W实际工作开始和移远后的终态，不作为DreamLand合法路径证明|
|跟随中断|中段setFollowMode(true)，自然释放后保持40tick，再false|正checkpoint保存、等待银行不变、自然重绑恢复剩余时间、唯一生产效果；实际保存NBT但不宣称重载|
|结构损坏|另一队头中段移除真实pattern方块|物理差异被独立检查，观察是否继续工作；不把源设计自动归类bug|
|拆除身份|另一队头已绑定时增设真实备用工作站以满足最后一座保护，再调用原demolishBuilding|旧head取消且无TaskCompleted/7oak产出；取消确认后follow=true夹具阻止后续拆迁回收污染本次银行账|
|证据|负控、冻结非空运行JAR/源码/编译输出，逐tick和事件、实际世界保存|独立NBT及事件核算一致，保存暂停chan_rem和建筑归属；报告失败/跳过/缓存及未覆盖项|

每阶段资源消费和产出均由源生产动作触发；资源注入与移动/控制均单独标fixture。控制发生在Smoke的ServerTickEvent.Post；运行时channel在ECS之前推进，暂停边界的实际剩余值以trace为准。原W到达是XZ阈值且工作后不重验距离，与DreamLand更严格的合法可达、actor有效性和耐久取消协议分开。

本probe不声称玩家网络权限、施工流程、全部导航地形、客户端GPU、保存重载恢复或CompCore/DLC receipt已验证。生产行为若偏离探针预期，先保存观测并判断夹具/源行为，不修改源规则来让探针通过。


实际运行 `20261008T093817Z-2e956207` 完成：负控8.07秒正确识别预期FAIL，实际短服27.11秒正常退出。4个业务场景、144项断言（包含逐tick稳定性检查）全通过，0失败、0跳过。388行连续tick trace、7条银行事件、3条TaskCompleted，独立审计解析5个实际保存快照及最终世界的银行、任务、建筑、实体region和方块palette。

|场景|实际边界|结果|
|---|---|---|
|正常导航和中段移远|tick60入建筑队列；38个等待导航样本；118开始读条前实际移动7.29458格，逐tick最大移动0.19824格，仅PATHFINDING/IDLE；125 remaining7时外部移远|132完成，工作时长14tick；完成时到stance中心XZ距离平方876.89035；唯一-56木/+7oak|
|跟随暂停和恢复|180开始；187 remaining7时设follow；188由原ECS释放，剩余6；228解除follow，240自然重绑epoch2|246完成，恢复后仅6tick；暂停40tick银行不变；保存NBT chan_rem6、head1、bid、step0、PENDING_ASSIGN，NPC FollowMode1，恢复快照为0|
|普通结构损坏|300开始；307 remaining7时实际移除(16,-58,0)的pattern方块|314照常完成14tick；区块NBT确认为air，建筑intact仍1；唯一-56木/+7oak，符合源受损建筑继续运转设计|
|工位拆除取消|360开始；367 remaining7时验证最后一座保护存在，放置并验证第二座真实工作站，再调用demolishBuilding|旧head4立即处于源COMPLETED但step0、remaining7、双绑定清空；无TaskCompleted、无生产扣入，观察到427；取消确认后follow=true隔离后续拆迁|

全部生产真实扣入发生在132、246、314。显式fixture初始+224木后，最终银行56木/21oak，未seed；最终银行NBT SHA256为`8c07bfdc641d83953a4c6d6c245ea2f54ca5673364fe419ece1f099e74ee0274`。独立审计同时核算原始事件，并确认取消task4不在活任务NBT。被拆建筑保存intact0和私有queue中的build:demolish_structure，后续拆迁与回收未验证；本结果只验旧生产head取消。源COMPLETED状态本身不能区分成功与取消，也不是CC/DLC耐久receipt。

启动前每阶段冻结104个实际classpathProvider运行JAR，共3104输入工件；每阶段结束hash一致。2702个源文件运行前后不变，2997个编译输出有SHA清单；独立工具再次重算最终运行工件、全部源和编译输出。`./gradlew build`成功，39项JUnit报告0失败/错误/跳过，但`:test FROM-CACHE`，明确记为缓存验证。场景源码SHA256为`e276e21bff836807046b94b55cae5fa61c3f4c77d030fc912b3b8975985b7ebc`。

重查入口：设置`WANDSCAPE_SMOKE_EULA`为已经接受的eula.txt路径，运行`bash scripts/run-neoforge-26.1-smoke.sh --server work-controls`；然后`/Users/flamingo/myvenv/bin/python scripts/verify-work-control-evidence.py build/smoke-evidence/<run-id>`。验后源码/证据/doc已对照review。本次仅测试profile入口增量，没有改生产API、规则或持久化格式。

完整原始运行目录为本工作树`build/smoke-evidence/20261008T093817Z-2e956207/`；持久副本为DreamLand主仓`.aidesk/tmp/wandscape-26.1/game-verification/20261008T093817Z-2e956207/`。按外层manifest验证保存副本；它包含原始世界、所有阶段快照、JSONL、独立NBT解析、hash清单、源码/编译输出快照和完整build日志。
