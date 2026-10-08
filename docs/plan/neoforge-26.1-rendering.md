# 26.1 实体与世界渲染迁移

日期：2026-10-08。目标版本：Minecraft 26.1.2 / NeoForge 26.1.2.114 / Java 25。迁移边界与总体验收沿用 [26.1 迁移计划](neoforge-26.1-migration.md)。本记录只覆盖实体、世界覆盖层与其共享几何提交；建筑 GUI 预览由并行界面迁移记录负责。

## 已实现差量

| 入口 | 提取内容与提交路径 | 仍待实际画面验证 |
| --- | --- | --- |
| 法师、游客、帽子、名字、状态、气泡、运输物品计数 | EntityRenderState / HumanoidRenderState 保存实体值，submit 使用快照与 CameraRenderState，原版手持物管线保留 | 多实体混合动作、帽子颜色、透明实体、GUI 人物预览、远距名字 |
| 魔法光束、施法与法阵粒子 | 光束方向、宽度、颜色、时间提取后交 Beacon 提交；renderer 保留整段光束包围盒；粒子迁至 SingleQuadParticle 与新 SpriteSet/provider | 起终点、整段裁剪、粒子纹理与全亮 |
| 建筑边界、施工幽灵、投影、扫描器、建筑/扫描 gizmo、道路预览与施工幽灵、样条、游客调试线 | ExtractLevelRenderStateEvent 采集；每帧 WorldGeometry.Frame 安装独立不可变批次；SubmitCustomGeometryEvent 仅提交几何。普通覆盖层有深度，xray gizmo/调试线关闭深度测试 | 透明前后关系、遮挡、线宽、摄像机运动与远距离精度 |
| 建筑静态缓存 | 按配置与四向旋转缓存方块模型几何；每帧提取已建遮罩；BlockModelResolver 同时解析普通与特殊模型并保留各自纹理图集。26.1 提交管线管理 GPU 缓冲 | 大型建筑性能、箱子/床/旗帜/头颅等特殊模型、资源重载后的纹理 |
| 总览与样条相机 | Camera.alignWithEntity(float) 尾部覆盖位置与朝向，后续 Camera.update 仍按最终相机计算视锥 | 两种模式进出、射线与显示位置一致 |

WorldGeometry 每帧建立新 Buffer，并安装包括空帧在内的新列表。冻结后的顶点是值记录，后续提交不读取实时实体、世界或编辑状态。世界顶点在提取时减相机坐标；缓存建筑模型在提交变换中减一次相机坐标。模型缓存不再直接持有旧 VertexBuffer；模型解析与网格生成保留缓存，GPU 上传与绘制交由目标版本的 feature 提交流程完成。已有资源重载入口继续调用 BuildingGhostVboCache.closeAll。

## 观察与问题

<!-- ISSUE: 旧 RenderLevelStageEvent、BlockRenderDispatcher、VertexBuffer 以及 EntityRenderer.render 签名在 26.1 已移除；初始全项目 compileJava 1509 错误。本范围已改为提取/提交入口，编译通过；实际游戏画面尚未验证，保留待验证状态。 -->

<!-- ISSUE: RoadGhostRenderUtil 原 placeholder cube 使用 QUADS 缓冲却为每面写六个三角形顶点，导致四顶点分组跨面。迁移时改为每面四顶点并使用无纹理 debugQuads；CPU 几何回归及实际水方块道路预览仍待验证。 -->

<!-- ISSUE: 独立诊断 Gradle init task 首次在 task 闭包直接访问 sourceSets，失败 unknown property。该失败只影响测试 classpath 读取，未执行测试；正式 compileJava 已独立通过。后续将使用 project.sourceSets 或正常测试任务验证。 -->

特殊模型带 sprite 时幽灵使用对应图集的 translucent 类型；不带 sprite 的模型保留其原有 render type。某些原版特殊模型采用 cutout，颜色 alpha 与实际半透明外观必须在 GPU 运行中核对，当前不声明完整透明表现已经验证。

## 验证证据

2026-10-08，整合服务端 `cef01c90`、Curios `8b1257d3`、界面 `ef3d09ed` 与预览 `07b12013` 后，在隔离渲染工作树执行：

```sh
JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-25.jdk/Contents/Home ./gradlew compileJava --offline --console=plain -I /private/tmp/wandscape-compat-diagnostics.gradle
```

结果：**BUILD SUCCESSFUL，0 编译错误、19 条弃用警告**。日志 `/private/tmp/wandscape-render-compile-5.log`。诊断 init script 仅追加 `-Xmaxerrs 10000`，不排除任何源码。当前 CPU 回归测试待执行，真实客户端/GPU 场景验证待执行；编译成功不作为画面、性能或功能完成证据。
