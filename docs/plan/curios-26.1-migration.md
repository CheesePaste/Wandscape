# Curios 15 迁移记录

日期：2026-10-08。目标：Minecraft 26.1.2 / Curios 15.0.0+26.1.2。保留法师饰品、命令、菜单与属性桥的现有入口。

## 已实现差量

- `CuriosCommand` 用 `ICurioStacksHandler` 的永久 `ADD_VALUE` 修改器替换已删除的 `growSlotType/shrinkSlotType`。修改器键为 `wandscape:npc_curios_command`，set 根据当前槽数计算差值，add/remove 累积本模组修改量；保留其他修改器。调用 Curios 自身 update 处理缩容移出物品、同步和永久字段存储。缺少对应槽类型的法师不再计为已修改。
- 槽位背景改用 CuriosSlotTypes 与新 Slot.setBackground；Level.isClientSide、ServerPlayer.level 按目标 API 迁移。
- 打开菜单包传入服务端实例槽位布局（类型顺序及实际数量）。客户端按该快照构建，不再用类型默认大小推算。槽位修改事件结束旧菜单，下一次打开取得新布局；避免继续使用旧槽位索引。
- 原有 CurioApi 桩接口仍由 [API 台账](../api-ledger.md) 单独标记；本次只迁移当前实际入口。

依据：[Curios 15.0.0+26.1.2 官方源代码制品](https://cdn.modrinth.com/data/vvuO3ImH/versions/dRnRThvD/curios-neoforge-15.0.0%2B26.1.2-sources.jar)，已核对 ICurioStacksHandler、CurioStacksHandler、CuriosCommand、SlotModifiersUpdatedEvent。Wandscape 采用独立修改器标识；槽数变化算法遵循 Curios 命令现行语义，装备倍率修改器仍由 Curios 最终结算。

## 验证与观察

2026-10-08，隔离分支基线 `9179f401` + 依赖及兼容检查点，Java25 全量 compileJava：**失败，2312 条错误 / 19 条警告**。本次所改的 5 个 Curios Java 文件无编译诊断；其余 GUI 和服务端的并行迁移尚未合入该工作树。该结果只证明编译诊断收敛，不代表模组完整 build 成功。

<!-- ISSUE: Curios 菜单客户端原先按实体类型默认槽数构建，服务端则按当前法师实例实际槽数构建；CuriosCommand 调整实例槽数后存在两端槽位索引错位。证据：原 NpcCuriosMenu 两个构造分支分别读取 ISlotType.getSize 与 IDynamicStackHandler.getSlots，打开包仅携带 entityId。已改为实例布局快照；联机操作、槽数变化关闭菜单以及保存重载均待真实游戏验证，问题保持待验证。 -->

待运行验收：有/无 Curios 两种启动；给法师 set/add/remove 槽位并装备物品；缩容后多余物品保留；菜单打开后再改变槽数；关闭并重新打开；保存、重载后实例槽数与物品一致。当前运行测试 **0 项**，这些功能保持未验证。
