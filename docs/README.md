# Wandscape 开发者文档（docs）

> 信息截至 2026-10-04 | Minecraft NeoForge 1.21.1

- **【何时读】**：首次接手模组开发、查阅系统设计决策、修改数据格式或排查反直觉问题时。
- **【不包含什么】**：面向玩家的指南书/手册（由游戏内 Tutorial/Guidebook 承载）、长篇叙述性架构设计（代码即事实源）、无坑模块的常规 CRUD 代码说明。

---

## 一、文档导航

当前 `26.1` 分支的实施与验证状态见 [NeoForge 26.1 迁移活清单](plan/neoforge-26.1-migration.md)；1.21.1 功能线会合到 26.1 的进度见 [1.21.1 → 26.1 功能同步活清单](plan/26.1-sync-1211.md)。本索引下的 1.21.1 考察资料用于定位迁移点，目标 API 以 26.1.2 源码复核。

| 文档 | 核心内容 | 何时查阅 |
|---|---|---|
| [adr.md](adr.md) | 架构决策记录表（ADR）：日期 + 决策 + 一句话原因；**§三 未决事项**记挂起的分支 | 准备重构设计、探究代码为何如此编写、或接手某个待定门控时 |
| [domain-notes.md](domain-notes.md) | 核心功能域避坑手册（NPC/游客/魔法/任务/建筑/仓库等） | 开发或修改对应功能域代码前 |
| [multiplayer-permissions.md](multiplayer-permissions.md) | **多人权限系统（多殖民地）功能说明**：四档能力表、当前操作的小镇（唯一真源 / 可切换=档位≥MEMBER / 跨重连持久化）、权限判定唯一入口与铁律（无 OP 旁路、禁空间推断）、统一网络网关与其当前覆盖率、邀请与成员流程（含转让镇长）、客户端「当前镇」单一真源、`ColonySavedData` v3 迁移链、友军名单成对 `linked`、已知缺口与关键裁定留档 | 改殖民地归属 / 成员 / 权限判定，新增任何「操作殖民地」的服务端包，动小镇面板或切换逻辑之前 |
| [agent-notes.md](agent-notes.md) | **跨切面工作方式与工具知识**：并发写入者下的提交口径、读大文件前的完整性对账、通用 / 复用取向、调试与 `Log.debug` 机制、`tools/jar-audit` 自检脚手架、未修风险与待实测（多人平行隔离、`FriendlyForce` 误伤） | 接手跨模块任务、与并发写入者共用工作区、跑本机工具、或提「这里缺个保护」类建议前 |
| [balance-baseline.md](balance-baseline.md) | **数值基线快照**：升级曲线与每级经验、游客线元素日产出、探索每箱元素/经验与组成、关键常量速查（刷新命令在文末） | 调平衡、评估某条产出线够不够、或写文档要引用具体数字时——**先查这里，别每次重跑 `balance/`** |
| [data-formats.md](data-formats.md) | 数据格式与迁移纪律（JSON/NBT/SavedData 规范） | 新增或修改数据文件、调整持久化格式时 |
| [file-layout.md](file-layout.md) | **文件落位总览**：三层落位（jar 内只读 / 数据包 / 运行时目录）逐目录清单、建筑包三来源与导出位置、15 个 SavedData 一览、生成器脚本到产物对照、「我要找的东西在哪」快查表 | 想找某个 JSON/建筑/配置躺在哪，或准备搬动某个落盘位置时 |
| [checklists.md](checklists.md) | 迁移与重构活清单（重构阶梯、PR 守则、发版清单、**§四 遗留待办**） | 版本迁移、大重构、发版或提交 PR 时 |
| [fabric-port-survey.md](fabric-port-survey.md) | **Fabric 1.21.1 官方移植考察报告**：规模/耦合量、六条平台接缝、事件映射表、难度分级、仓库结构选择面 | 评估双 loader 官方版可行性或规划长期仓库演进时 |
| [neoforge-26-upgrade-survey.md](neoforge-26-upgrade-survey.md) | **NeoForge 26.1 升级考察报告**：版本线/工具链变化、全库契约改名与深水重写分区、分项难度表、与 fabric 移植横评 | 评估升级到 Minecraft 26.1 / NeoForge 26.1 的体量与难易，规划升级顺序时 |
| [forge-1201-downgrade-survey.md](forge-1201-downgrade-survey.md) | **降级到 Forge 1.20.1 考察报告**：区分「loader 改名」与「MC 版本差」两类成本、64 个 NeoForge 导入逐类判定（47 有对应 / 17 需改造）、数据包静默失效清单、第三方 1.20.1 可用性逐包比对、三者横评 | 评估降级到 Minecraft 1.20.1 / Forge 的体量与难易，或想弄清「哪些改动与 loader 无关」时 |
| [guidebook.md](guidebook.md) | **手册全流程（内容 · 文风 · 管线 · 美术）**：md 单源 → 帕秋莉 JSON / 无帕秋莉时的兜底屏两处渲染、「改什么 = 改哪里」唯一源表、玩家文案文风（只写「做了什么」不写能力清单，附我们踩过的真实反例）、md→帕秋莉映射表与样式栈两个坑、生成与分页自检、书皮 512×256 的 23 类槽位全表与美术产出清单 | **动手写或改任何玩家看得到的文案之前**——手册条目、物品/魔法介绍、JEI 信息页、界面标签；改 `guidebook/*.md`、重生成手册、替换手册美术素材、或接续解锁与入口收口时 |
| [guidebook-screenshots.md](guidebook-screenshots.md) | **手册配图的拍摄清单**：逐条截图位（截哪个界面、从哪进、画面上必须出现什么）+ 拍摄与出图规格（100×100 取景、256 画布、字高约束）+ 分页器吞图片页的实测缺陷与修复方向 | 给手册补真实截图、或发现加了 `![]()` 后图不出现时 |
| [lang-pipeline.md](lang-pipeline.md) | **语言文件生成管线（lang_src 单源 → lang/zh_cn.json + en_us.json）**：为什么这么拆、源文件分法、编译期校验（中英齐全 / 占位符对齐 / 产物漂移）、以及「为什么不按命名空间拆 / 不自写加载器」的决策留档 | 加或改任何上屏文案、新增界面、或想动 `lang/` 下那两个 JSON 时 |

---

## 二、架构速查

**6 顶层包 + 13 核心业务功能域**，废除过度专业化分层与搭桥。`content/` 下按业务划 13 域（colony / building / command / npc / tourist / production / road / magic / task / warehouse / element / items / tutorial），跨域基建收 `foundation/`，公开契约在 `api/`，第三方集成在 `compat/`（compileOnly），装配与生命周期在 `impl/`。

**归属原则、硬规则与避坑清单见仓库根的 `AGENTS.md`（唯一真源），本节不再复制。**
