# Furniture client World retention repair — 2026-12-10

已修复并应用一个可独立复现的家具镜面缓存保留路径：`MirrorRenderer.mirrorGlobalRenderer -> RenderGlobal.field_181024_n -> TileEntity.field_145850_b -> departed WorldClient`。仅替换家具 JAR 的 `MirrorWorldLifecycle.class`，Java 8 / major 52；一轮聚焦差分测试通过。**QA 中六个旧 World 告警的真实 GC root 仍未证明，不能把六次告警全部归因于家具。没有实测工作集（WS）节省。**

## 范围与集成

本工作者仅写入 `patches/memory-6gb-domination/world/`、本报告和 `instance/game/mods/furniture-6.3.1-1.12.2.jar`。QA 原件只读。未编辑 FoamFix、OptiRefine、Foundation、其他工作者的脚本、文件或 Git 索引；未提交、未推送、未启动游戏。Foundation 与最终集成由父任务负责。临时 JAR、引用类路径、测试 fixture 和工具类均在 `world/.work/`，由局部 `.gitignore` 忽略。

原有 `patches/MirrorWorldLifecycle.java`、`patches/PatchFurnitureMirror.java` 已阅读，未越界修改。新增源码 `world/MirrorWorldLifecycle.java` 延续前者，保留原有的渲染绑定、纹理删除、实体引用和异步调度逻辑。后续重建应使用 `world/build.py`；原 `PatchFurnitureMirror` 是旧版结构补丁，不应再对已打补丁的当前 JAR 重跑。

## 告警证据与归因边界

精确路径、原件 SHA256、按 LF 计算的原始行号及摘录保存在 [world/qa-evidence.json](world/qa-evidence.json) 和 [world/qa-excerpts.txt](world/qa-excerpts.txt)。复制出的 `instance/game/logs` 记录与顶层日志不是独立实验，不能重复累计告警。

`F:/反重力项目/GCR/.cache/launch-60s-qa/v135-final-qa-01/latest.log`：

| 原始行 | 时间 | WorldClient 身份 | 维度 | 日志中的 chunk cache |
| --- | --- | --- | --- | --- |
| 17961 | 01:20:09 | `13c6187a` | 0 | 82, 82 |
| 17964 | 01:20:11 | `9321f0d` | 56 | 144, 144 |
| 17977 | 01:30:15 | `3969328f` | 0 | 100, 100 |
| 17985 | 01:32:01 | `1807a714` | 1 | 169, 169 |
| 17986 | 01:32:02 | `4a884d1` | 0 | 121, 121 |
| 17997 | 01:33:52 | `484454af` | 1 | 169, 169 |

六条均为卸载 60 秒后仍存活。17962 行原文为 “This may be due to a world leak, or there is little memory pressure.” 日志没有具体持有者、强引用链或镜面使用记录。

`WorldNuller$UnloadEntry.before.javap.txt` 说明检测机制：`worldRef` 是 `WeakReference<World>`，构造器偏移 5–13 建立弱引用；`tick(long)` 偏移 29–39 在超时后读取弱引用，239–276 输出存活提示。默认分支的单次存活检查不是 GC root 分析，也没有建立长期不可回收的证明。该机制本身未发现强引用旧 World 的证据。

`startup-wave3-final/latest.log` 没有上述存活告警；这仅描述该日志，不能当作卸载修复验收。该实例和 `v135-final-qa-01` 的家具 JAR 均为同一基线 SHA256 `91fac0f541bc8adf5553b30f0ee05edf707a60bb71dd28851cbafbd09972adc3`，已包含旧生命周期补丁。

`visible-functional-12` 已找到，位于同一 QA 根目录。其 `NOT_ACCEPTED.txt:1` 明确记录：2026-12-05 用户通过物理 Escape 中止，实例已终止，没有启动或机械验收证据。该日志没有上述告警，不作为成功验收。

`F:/反重力项目/GCR/.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-27-metrics.txt` 位于另一个缓存实例，不能混称为此次 QA 的补丁前后实验。原始记录：

| 原始行 | 2026-12-02 历史菜单数据 |
| --- | --- |
| 5 | 菜单 18:55:54+08:00；elapsed 258.796 s |
| 6 | 18:56:30.7326545+08:00：WS 6,124,789,760 bytes；private WS 6,060,744,704 bytes；private bytes 6,403,530,752 |
| 9 | G1 reserved 5,242,880K；committed 3,833,856K；used 3,342,826K |

它未测量旧 World 保留，不能据此计算本补丁节省。指定 QA 树未找到 `.hprof` / `.hprof.gz` / `*heapdump*` 输入；未执行任何堆转储分析，因此精确运行时 GC root 与 retained size 均未证明。

## 已核实的家具字段与监听器

| 路径 | 精确证据 | 处理结论 |
| --- | --- | --- |
| `MirrorWorldLifecycle.boundWorld` | 旧源码 `forRender/bind/unload`；`MirrorWorldLifecycle.before.javap.txt`：unload 147–173 对相同 World 解绑/重绑 | 旧补丁已经处理，保持原行为 |
| `MirrorRenderer.registerMirrors -> EntityMirror.field_70170_p` | `MirrorRenderer.before.javap.txt:418` 的静态构造器创建 ConcurrentHashMap；helper unload 25–100 按相同 World 删除纹理与键 | 保留既有修复 |
| `ClientProxy.backupEntity/renderEntity -> Entity.field_70170_p` | helper unload 103–144 清理；`ClientProxy.before.javap.txt:281` 的事件处理器只接受 WorldClient 并调用 `gcr$unloadMirrorWorld` | 保留既有修复，并在 helper 本身再次拒绝服务器 World |
| `World.field_73021_x -> mirror renderer` | `World.reference.javap.txt:75` 声明监听器列表；`RenderGlobal.reference.javap.txt:1016` 的 `func_72732_a` 偏移 0–12 移除旧监听器、62–64 替换 World、71–73 注册新监听器 | 没有证据认定这是未处理的家具监听器泄漏；从旧 World 指向 listener 也不等于 inbound GC root |
| `MirrorRenderer.mirrorGlobalRenderer -> RenderGlobal.field_181024_n -> TileEntity.field_145850_b` | 镜面静态构造器 6–16 保存 MirrorRenderGlobal；它继承 RenderGlobal 且未重写 setWorld。`RenderGlobal.reference.javap.txt:39` 声明私有 final TileEntity 集合；`TileEntity.reference.javap.txt` 的 `func_145831_w` 0–4 返回 World | **此次独立复现并修复的遗漏路径** |

`RenderGlobal.func_72732_a(null)` 在 83–136 清理 chunk-update 集合、render-info 列表、ViewFrustum 和 dispatcher，但没有读取或清理 `field_181024_n`。`func_72712_a()` 的 195–206 会清理该集合，但该方法只在新 World 非 null 时执行；退出后没有下一次加载，集合可继续持有旧 TileEntity。

镜面类继承链、静态强引用和 TileEntity 到 World 的边均有字节码证据；在缓存非空的测试条件下，既有卸载后仍保留这条链。**这证明可达的家具生命周期缺口，尚未证明 QA 当时缓存非空或该链是六个 World 的实际 GC root。**

检查了当前 OptiRefine 的 `MixinRenderGlobal`：已有 world-change hook 重置 DynamicLights、ChunkVisibility、RenderEnv 和备用 render-info 列表。该 mixin 对 `field_181024_n` 的现有引用出现在渲染遍历，未发现新增清理。参考类路径由当前 vanilla + Cleanroom 实际 binpatch 生成，输入 SHA 已验证；它是 **mixins 之前的离线引用**。没有把它称为实际运行的已合并 OptiRefine 类。

## 修复行为

[world/MirrorWorldLifecycle.java](world/MirrorWorldLifecycle.java)：

1. `unload` 第 38 行直接拒绝所有非 WorldClient（包括服务器 World 和 null）。原本 Forge handler 已有相同客户端检查，现在 helper 可独立安全调用。
2. 保持既有主线程调度、镜面纹理/实体清理、延迟卸载时的活动 World 绑定。
3. 完成原有卸载逻辑后，使用 Forge 现有 `ReflectionHelper.findField` 获取 `field_181024_n`（兼容 MCP 名 `tileEntities`）。显式 String 数组选择现有 varargs API，不依赖环境选择的字段重映射重载。只缓存 Field 元数据。
4. 在集合的既有 monitor 下，仅选出 `tile.func_145831_w() == departed` 的 TileEntity，通过现有 `renderer.func_181023_a(removed, emptyList)` 同步更新接口移除。没有清空整个集合，也没有清理另一个客户端或服务器 World 的条目。

未新增游戏事件监听器、全局 World 注册表、Minecraft/OptiRefine 混入或额外运行时辅助类。

## 一轮聚焦验证

执行命令：`python patches/memory-6gb-domination/world/build.py --apply`。最初编译发现缺少已有 Guava classpath，补入依赖后，生命周期差分进程只执行了一轮；没有全量测试和游戏启动。

构建复用现有 `patches/JeiFoamPatchIO.java`、ASM 9.10.1、`patches/geckolib-tree-index/run.py` 的原始 ZIP 记录写入器，以及只读 QA 的 `RenderClassPath.java`。所有 scratch 路径重定向到 `world/.work/`，禁用导入时 pycache 写入。未修改上述已有框架。

`PrepareWorldFixtures.java` 将当前 Cleanroom 引用中的三个**原始方法体**移植到最小测试环境：`RenderGlobal.func_72732_a(WorldClient)`、`RenderGlobal.func_181023_a(Collection,Collection)` 和 `RenderManager.func_78717_a(World)`。协作者是测试替身，未运行真实 OpenGL、工作线程或 mixin 引导；这不是游戏功能验收。Forge ReflectionHelper 使用已安装的真实类。

[world/focused-test.log](world/focused-test.log) 的结果：

```text
BASELINE global_tile_to_old_world_retained=true
CANDIDATE global_tile_to_old_world_retained=false
PASS delayed old-client unload preserves active client and server-world entries
PASS server World and null unload are no-ops
PASS client-thread scheduling and replacement active-world binding
PASS previous mirror removal and duplicate unload behavior
ONE_FOCUSED_ROUND PASS; Minecraft not launched; no WS measurement
```

同一轮检查验证了原来的世界/listener 解绑、纹理删除、实体引用清理，服务器 World/其他客户端条目不被删除，非客户端线程延迟执行后仍保持新 World 的渲染器/RenderManager。重复卸载和单个镜面移除保持原行为。

ASM BasicVerifier 与 `java -Xverify:all` 均通过；运行时替换类、测试与新测试工具均 major 52。仅复用的离线 Java 工具框架按其现有 Java 21 语法编译，未写入家具 JAR。

## JAR 完整性与哈希

[world/verification.json](world/verification.json) 是机器可读验收记录；[world/entry-hashes.json](world/entry-hashes.json) 列出全部 2,380 项的前后内容 SHA256 和原始 local ZIP record SHA256。

| 对象 | Before SHA256 | After SHA256 |
| --- | --- | --- |
| 家具 JAR | `91fac0f541bc8adf5553b30f0ee05edf707a60bb71dd28851cbafbd09972adc3` | `0da935323ee4e2a7e14be6bb904829a5784431881e5b6ed5387b578e84a4207a` |
| `MirrorWorldLifecycle.class` | `36026680d33ff586b4f23eb60b762bf4236a53d21a7764de5b29c91d304f5574` | `bc97ca9be4aa3be8ce4de19adc971331e9b31117924e2f18e3e3058e6d5f87fb` |
| `MirrorRenderer.class`（旧补丁） | `e8525952d2b72b1719208dc8133fbcfb949785d9172a1b9b05100020a8d6fc06` | 相同 |
| `ClientProxy.class`（旧补丁） | `ed003723c6a7171ff5d3a0607572848cf26278d898b4fe4517fd9ef5938829c4` | 相同 |
| `MirrorRenderGlobal.class` | `f7f19f83e8da2a72607ab0d5b8e0aa4469bd042e7976e6a8ea959a2178ed8cc3` | 相同 |

只有一个 entry 改变；无新增/删除 entry。其他 **2,379 项内容和原始 ZIP 本地记录逐字节相同**，包括所有先前补丁。其他 central directory 记录除位置偏移外相同；条目顺序、archive comment 保持，CRC 全部通过，无重复条目。替换前检查安装目标仍等于快照，并在授权 JAR 路径执行原子替换后核对 SHA256。

## 越界模块的下一步

[world/OUT_OF_SCOPE_INSTRUMENTATION.md](world/OUT_OF_SCOPE_INSTRUMENTATION.md) 提供可独立实现的 Forge 客户端只读探针规格：弱引用/ReferenceQueue 限长追踪、准确的 field/hook、定时身份对比、日志边界和未来 heap-root 分析流程。OptiFine CustomGuis/PlayerController、RandomEntities、Shaders 和 OptiRefine primary renderer 是有具体字段证据的**观测目标**，没有被断言为六次告警的元凶；规格还记录了它们已有的清理机制，避免重复造轮子。

最终运行时告警是否消失、旧 World 实际 retained size、真实 WS/private-WS 改善均留给父任务未来获准的集成测量。本次没有相应实测结论。
