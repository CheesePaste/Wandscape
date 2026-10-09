# NeoForge 26.1 小镇身份保存路径与写入顺序

本修复属于 Wandscape 26.1 的普通存档行为。`ColonySavedData.saveNow` 没有 DreamLand 模块依赖；同一修复可用于上游 Wandscape 与派生 DLWandscape。

## 实际观察

2026-10-09，真实专服创建三个无玩家 founder 的小镇后正常保存退出，新 JVM 的 `ColonySavedData` 却读取为空。同步方法写入 `<world>/data/wandscape_colonies.dat` 后清除了 dirty；26.1 的 `SavedDataType` 则从当前维度存档目录内 `data/wandscape/wandscape_colonies.dat` 读取。本轮 overworld 实际路径为 `<world>/dimensions/minecraft/overworld/data/wandscape/wandscape_colonies.dat`。原始两份 NBT 分别包含三个身份和空列表。观察编号 DL-GATE-07，原始游戏 run `20261009T021341Z-069871c5`。

另一个独立问题是直接同步写与 `SavedDataStorage` 既有异步队列没有排序。真实 `SavedDataStorage` 加真实 `ColonySavedData.save/load` 的独立进程探针先排队身份 A 的快照，再同步写 A+B，最后释放旧 IO：磁盘从两个身份回到一个，dirty 已为 false；新 JVM 只恢复 A。先等待实际 `pendingWriteFuture` 再同步写当前值的对照则恢复 A+B。观察编号 DL-GATE-09。这个探针操作真实存储和序列化，并不冒充直接调用需要 ServerLevel 的 `saveNow`。

## 当前实现

`saveNow` 在既有同步保存边界依次执行：

1. 每次显式调用先设置 dirty（即使当前为 clean，也允许重试此前被吞掉的异步 IO 失败），等待当前 `SavedDataStorage.pendingWriteFuture`，排空此前已排队的 IO。
2. 序列化当前小镇数据并复制 NBT。
3. 使用该 storage 的 `getDataFile(FACTORY.id())` 得到正常加载使用的准确路径。
4. 创建目标父目录，通过 NeoForge `IOUtilities.writeNbtCompressed` 写入；IOException 时保留 dirty，正常完成才清 dirty。

两处非公开 vanilla 成员通过 NeoForge access transformer 开放，路径规则不复制到业务代码。`scheduleSave()` 在没有 dirty tags 时返回新 completed future，因此不能把 `saveAndJoin()` 当成排空已有 IO 的替代。

父目录创建不可省略：真实 `IOUtilities` 在缺少目标父目录时抛 `NoSuchFileException`，不会自行创建目录。该负例已经独立执行，文件缺失且 dirty 保留。

以上是普通游戏保存顺序，不是断电保证，也不是外部系统的交接持久确认。前序 future 完成仅证明排序；原 Minecraft 异步 IO 会记录并吞掉 IOException，不能把其正常完成解释成旧快照已落盘。

## 验证与边界

修后真实专服 run `20261009T022801Z-b7ec7d31` 创建三个小镇并进行三次新 JVM 重启，均从正常 SavedData 路径恢复真实 UUID；Python 独立读取小镇、账本、任务、建筑队列四份 NBT，确认保存值保持。同一真实 ServerLevel 场景另删除夹具自己的正常保存文件，将数据显式置为 clean 后调用 `saveNow`，独立读取 NBT 仍恢复三个身份，验证 clean 状态也执行当前值重写。该运行另有 authority 集成检查，其覆盖不算作本普通保存修复的权限能力。

独立写入顺序探针包含 unordered、ordered 各自写进程与新 JVM readback，以及缺父目录负例，五次执行均 exit 0，输入与编译类 hash 前后相同。证据保存在 DreamLand 工作区 `authority-callsite-review/saveddata-order-probe/report.json`，完整根目录见本次交付报告。

旧版已经写到错误根目录的身份数据仍需显式恢复方案。当前修复保证后续正确写入，不自动合并两个存档来源，也不会删除旧文件。
