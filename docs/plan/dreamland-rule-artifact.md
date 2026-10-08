# 独立规则工件

`./gradlew rulesJar` 输出 `build/libs/wandscape-2.0.12-rules.jar`，包含当前main输出中的 `ProductionRules`、`ColonyIncome`、`ChannelTiming`、`ElementType` 四个class，以及nodewood和minecraft_oak_log原资源。它们与游戏入口使用同一编译类，避免兼容包抄写另一套成本/收益/时长算法。规则行为与边界见[源规则提取](./source-production-rules.md)。

该工件用于DreamLand独立兼容包的固定快照求值，未包含MC/NeoForge类型、注册、可变银行或任务调度器。ElementType保留Gson SerializedName注解；消费者解析原JSON时显式提供Gson依赖。完整Mod发行JAR保持原构建入口，rules分类工件不会作为可独立加载的Minecraft Mod。

构建方和runner应保存此JAR、两份资源与源码hash。调用方固定有效配置/profile，校验可表示域、工作完成和资源/容量前置，再以readSet提交同一native store。打出工件本身不证明已完成游戏写者接管、NPC卸载推进或完整行为兼容。
