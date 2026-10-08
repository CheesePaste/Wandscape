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

这是集成客户端/单人服务端、仓库持久化和 GPU 预览的实际运行。直接调用银行的方法用于隔离存储迁移，尚未覆盖 TaskRequest→调度器→NPC 采集/合成链；`60−56=4` 不是 S0 端到端任务证据。预览像素断言证明两个真实渲染路径产生图像，视觉正确性仍结合保存截图核对。专用服务器、联网菜单交互、完整物品颜色语义、世界覆盖层、NPC 动画与皮肤、兼容模组矩阵分别需要额外场景。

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
