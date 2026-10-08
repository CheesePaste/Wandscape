# 26.1 尚未支持的可选兼容

2026-10-08，以 Minecraft 26.1.2 / NeoForge 26.1.2.114 为迁移目标。Iron's Spells、Goety、Touhou Little Maid 的发布项目目前未提供可核实的该目标构件；三项集成本轮状态为 **unsupported**。Wandscape 自身法术、工人和任务链继续迁移，未将第三方施法/女仆登记计为可用功能。

## 依据

分别查询作者维护的 Modrinth 发布项目，使用 `game_versions=["26.1.2"]` 与 `loaders=["neoforge"]`，三者均返回0版本；项目声明的最高MC版本仍为1.21.1。查询发生于2026-10-08，后续需重新核实；它不证明未来上游不会发布。

- [Iron's Spells 项目](https://modrinth.com/mod/irons-spells-n-spellbooks)及[作者源码](https://github.com/iron431/Irons-Spells-n-Spellbooks)。
- [Goety 项目](https://modrinth.com/mod/goety)。
- [Touhou Little Maid 项目](https://modrinth.com/mod/touhou-little-maid)。

## 当前行为与保留内容

三个 `*Compat` 入口提供 `isSupported()` 和原有 `isLoaded()`，当前均为false。启动会通过现有 `Log` 记录未支持原因；若发现同ID模组已安装，记录warning，避免将物理安装误当已验证的适配。调用 `cast` 明确返回false并记录原因；识别、槽位和合成定义查询保持不可用结果，不触发扣费、施法或女仆登记。现有保存的法术/聚晶身份不在此步骤删除。

旧完整实现原样保存在 `src/compat-1.21.1/java/com/wsteam/wandscape/compat/{ironspellbooks,goety,tlm}/`，来源为 `cba249863f0eb068d49c4d68330562dd64de41db`。这是移植参考，不属于Gradle的 `main` source set，也不打入26.1产物。当前main保留第三方类型之外的调用入口；只被旧集成内部使用、签名直接暴露旧第三方类型的方法随旧实现保留，不创建仿冒第三方类。

`MaidColonyAttachments`继续注册 `wandscape:maid_colony_state`，自有状态改为26.1实际 `ValueIOSerializable` API，保持v1的 `v`/`level`/`base`存储形状及v0默认迁移。未知新版本明确拒绝。该附件保留不代表女仆工作能力已接通，旧MC世界整体迁移仍单独验收。

## 验证与后续

在共享工具链及依赖基线 `9179f401` + `2a1e75c5` 上运行Java25 `./gradlew compileJava --console=plain`（最高10000错误），全量编译仍有2320错误、22警告，待服务器/GUI/renderer并行迁移合流。三个已门控包未出现编译诊断；此项属于源码/编译覆盖，当前游戏运行验证0次、第三方兼容运行验证0项。原始兼容参考逐文件与来源commit进行字节比对；当前active源码无三项旧第三方类型import。

恢复某项兼容时，先核实上游26.1构件与实际API，再把对应行为从参考源码移回main，补精确依赖并实测施法、物品返还/存档或女仆任务登记。分别记录能力状态，避免仅将 `isLoaded` 改成模组存在判断就宣布恢复。
