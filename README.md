# GreedyCraft 1.12.2 Cleanroom + Java 25 + Rust 加速优化版 (v1.3.6)

[![Minecraft](https://img.shields.io/badge/Minecraft-1.12.2-62B47A?style=flat-square)](https://www.minecraft.net/)
[![Cleanroom](https://img.shields.io/badge/Cleanroom-0.7.16--alpha-4C9AFF?style=flat-square)](https://github.com/CleanroomMC/Cleanroom)
[![Java](https://img.shields.io/badge/Java-25%20LTS-ED8B00?style=flat-square)](https://learn.microsoft.com/java/openjdk/)
[![Rust](https://img.shields.io/badge/Rust-gc112--native-DEA584?style=flat-square)](#目录结构)
[![License](https://img.shields.io/badge/Original%20Code-MIT-blue?style=flat-square)](#致谢与许可说明)

基于 **GreedyCraft 1.35.2.118.0-fix（Minecraft 1.12.2 / 545+ 模组）** 深度迁移至 **Cleanroom + Java 25 LTS + Rust 原生预热加速** 的完整优化发行版，重点解决原版 Java 8 启动慢、内存占用高、区块加载空洞/滞后、光影切换卡死与偶发停顿问题，并提供**标准画质、低端机流畅及低配 60 FPS 三种启动方式**。

---

## v1.3.6 核心优化（90 秒内启动 · 开放 8G 堆与 6 区块 ~6 GiB · 零报错 · 区块/光影/帧时间全面根治）

- **启动速度突破 1.5 分钟（`81.28 s` / `87.33 s`）**：
  - 引入 **Java 25 AOT 缓存** + **Foundation `TransformedClassCache` v4**（覆盖 55,864+ 类、紧凑开放寻址表、启动后自动释放空闲句柄，并在进入标题界面完成一次落盘后暂停游玩期全量重写，消除游玩中 255 MB 全局锁卡顿）。
  - 自研 **`gc112-resource-fastpath-1.0.jar`** 新增 7 项启动期快路径（懒加载 `SearchTree`、零正则 `TextFormatting`、`FolderResourcePack` 索引、OptiFine `ResUtils.collectFilesZIP` 精简缓存等），实机可见窗口（`-VisibleWindow` 1920×1080）从冷启动 `175.6 s` 压降至热双缓存 **`81.28–87.33 s`**（Surge `75.37–81.19 s`），`47,493` 张纹理图集缓存 `48–61 ms` 命中。
- **开放大堆上限 + 标准 6 区块无光影 ~6 GiB**：
  - `balanced` 标准档不再锁死 4G：`>= 20 GiB` 主机默认 `-Xms2048M -Xmx8192M`（`12–20 GiB` 主机 `-Xmx6144M`），`-XX:MaxDirectMemorySize=1024M`，玩家可自由开启光影并拉高至 12–16 区块视距；同时通过精细 G1 堆控制与后台归还（`-XX:+ExplicitGCInvokesConcurrent`、`-XX:MaxGCPauseMillis=50`），在标准 6 区块无光影下主世界实测维持在 **`~5.96–6.09 GiB`** 工作集。
- **零模组报错与光影秒切防崩**：
  - 零拷贝 `StbPngDecoder`（消除 95,000+ 临时字节数组分配）、保留精简 `RESUTILS_ZIP_CACHE`（切光影 CTM 扫描从 `28,000 ms → 18 ms`，提速 **1,555×**）、选择性跳过光影重载无关监听器、加载期间窗口消息泵防 Windows 无响应。
  - 修复 `StellarCore` 与 `TConstruct` `ModifierModelLoader` 重载方法名错配（`onResourceManagerReload` vs `func_110549_a`），彻底消除切换光影时的 31 条 `tconstruct-API` / `conarm` 报错，并降级 `cyclicmagic` 新玩家空档误报，全流程实机验收 **`runtime_errors = 0`、`crafttweaker_errors = 0`、`cleanmix_critical = 0`、`crash_reports = 0`**。
- **区块加载提速、空洞自愈与 1% Low 帧平滑**：
  - [chunkgenlimiter-1.1-core.jar](patches/chunk-turbo/)：服务端 `PlayerChunkMap` 已生成区块发包上限 `81 → 128`，客户端 `ChunkRenderDispatcher` 均衡 **4 线程 / 8 构建器（2:1）**；为 `ChunkProviderClient` 注入无分配 `StampedLock` 乐观读消除飞行卸载竞态；修复 `RenderGlobal.updateChunks` 与 `setupTerrain` 近身同步重建清脏竞态；修复 `ChunkRenderWorker` 缺邻块早退丢重试并内置 250ms 轻量空洞自愈器（自动清理过期 `RenderChunk.chunk` 缓存、带 4 秒冷却防空转）；关闭 `ofFastMath` 消除低头视锥误剔除。
  - 根治 `MemoryCleaner` 因除以已提交堆导致每 30 秒 2–3 秒全停顿 STW 的隐患（`forceCleanPercentage=100`，保留进服与跨维度并发清理），平滑单 tick 区块与 CQR 地牢生成预算。主世界探索实测 **559–671 FPS**、P99 帧时间 **`8.08 ms`（124 FPS 1% Low）**，稳态 **694 FPS** / P99 **`3.60 ms`（278 FPS 1% Low）**、20 TPS 锁满。[完整实测与补丁记录](MIGRATION_LOG.md)

---

## 核心特性

- **现代底层引擎**：**Cleanroom `0.7.16-alpha`** + **Microsoft OpenJDK 25.0.5.1 LTS** + **Fugue `0.25.5`** + **Scalar `2.11.1`** + **ConfigAnytime `3.0`**
- **Rust 启动前预热（`gc112-native`）**：多线程预读全部 536 个模组 JAR 与 151 个脚本（约 640 MB），仅需 ~1.35 秒即可完成坏包/阻断预检并预热系统页缓存
- **完整光影与连接纹理支持**：**OptiFine `1.12.2 HD U G5`** + **OptiRefine `0.3.0-alpha`（含自研 `CtmSpriteBridge` 补丁）**，保留完整光影菜单（内置 `ComplementaryShaders_v4.0.2.zip`）并完整恢复 Chisel/CTM 419 张连接纹理
- **内存与区块加载双优化**：
  - 标准档的 G1 堆从 1.5 GiB 起步，最大堆随设备内存调整至 5–10 GiB。低端档保留 5 GiB 上限。两档均启用紧凑对象头和字符串去重，NIO 直接缓冲区上限为 1 GiB。区块调度器默认最多保留 10 个池内构建器及 1 个同步构建器。
  - 放开 `ChunkGenLimiter` 区块生成节流、优化 OptiFine/StellarCore/ChunkAnimator 区块刷新管线，消除高速移动时的虚空空洞
  - **全档位不锁帧**（`maxFps:260`、`enableVsync:false`）
- **后期机器阵列**：Thermal Expansion 的空闲机器按位置分散进出货和开工检查。检查间隔仍为 32 和 4 tick；使用高、低电平红石控制的机器保留原来的检查时刻。Mekanism 的机械流体管和加压气体管只在有拉取面时检查相邻容器，适用于长距离输送和大量中继管道。
- **低端机开箱即用**：独立 `低端机流畅启动-GreedyCraft-112.2.bat` 一键关闭光影、Better Foliage、PBR 法线/高光贴图与 4 个 PBR 材质包，首次运行自动备份标准配置，随时可无损还原

---

## v1.3.5 便携快照、内嵌图集与 AE2 修复

- **便携模型快照 + 内嵌默认图集布局**：StellarCore 改为按文件相对路径、字节长度与 CRC32 计算便携模型指纹（不受解压路径与时间戳影响），并在 JAR 中内嵌默认贴图布局。新路径首次解压（无本地 stitcher 缓存）实测直接命中 `23,454` 个模型快照与 `6,653` 个方块状态快照，`47,472` 张纹理 `0 extra` 仅耗时 `284 ms` 完成拼接；同机入口至主菜单实测降至 **152.96–168.53 秒**（约 2 分 33 秒至 2 分 48 秒）。
- **AE2 兼容与方向同步修复**：修复 `AEBaseTile.writeToStream` 同步未初始化方向字段导致新建 Sky Stone Chest 异常的问题，并关闭 `ChunkTileEntityMapImprovements` 以恢复 AE2 空间 IO 对原版 Chunk `HashMap` 的兼容。
- **启动器与发布校验加固**：启动器新增 `-VisibleWindow`、默认 2 秒连接/读取超时以防止老模组联网卡顿，修复 PowerShell 5.1 `-Wait` 退出码捕获；打包器强制校验 514 个生产模组及内嵌图集 SHA-256。[详细改动与实测记录](MIGRATION_LOG.md)

## v1.3.4 启动实测

在 31.8 GiB 内存、RTX 3070 Ti 的 Windows 主机上，保留标准档的 16 个材质包、使用已有图集缓存并关闭光影，v1.3.3 从启动入口到主菜单响应耗时 189.986 秒。v1.3.4 候选包较快的一轮耗时 176.510 秒，比这个基线缩短 13.476 秒（约 7.1%）。相同补丁在负载较重的另一轮耗时 250.254 秒。首次启动和进入存档的耗时需要分别计算。[实测条件与改动](MIGRATION_LOG.md)

## v1.3.3 工厂实测

1080p 基准使用 40 座多方块机器与 10 台单方块加工设备，采集跨区块移动、物流堵塞和恢复时的客户端帧间隔、服务器 tick、能耗与实际入箱产量。见[本版实测记录](MIGRATION_LOG.md)与[可复现的混合工厂基准](https://github.com/WJ1752/greedycraft-1.12.2-cleanroom-rust/tree/main/benchmarks/mixed-factory)。

## 实测性能演进（Boot 13 → Boot 27）

测试环境参考：Windows x64 / i7-12700F / 32 GiB RAM / RTX 3070 Ti（545+ 模组，实机启动至自定义主菜单）。

| 阶段 / 配置 | 启动耗时（至主菜单 / Surge） | Java 堆（已用 / 已提交） | Windows 工作集 / 任务管理器内存 | Chisel `-ctm` 纹理 | 新增崩溃 |
| --- | --- | --- | --- | ---: | ---: |
| **Boot 13**（迁移初期基线） | `~417 s`（17 阶段 `417.8 s`） | 进图 `6,786 MiB` (83%) | — | 84（缺失） | 0 |
| **Boot 17**（ZGC + StellarCore） | `~302 s`（17 阶段 `276.8 s`） | `5,458 / 7,322 MiB` | `10.26 GB`（TM 仅计入部分共享堆） | 84（缺失） | 0 |
| **Boot 21**（G1GC 7G 标准光影） | `~254 s`（Surge `237.0 s`） | `5,078 / 7,168 MiB` | `10.00 GB`（Private `12.07 GB`） | 84（缺失） | 0 |
| **Boot 23**（CTM 修复 + low 6G） | `~197 s`（Surge `184.8 s`） | `4,617 / 5,008 MiB` | `7.48 GB`（`6.96 GiB`）/ TM `6.90 GiB` | **419（完整）** | 0 |
| **Boot 27（v1.3 6 区块默认 · 5G）** | **`~259 s`（Surge `241.7 s`）** | **`3,264 / 3,744 MiB`** | **`5.70 GiB` / TM `5.65 GiB`（Private `5.96 GiB`）** | **419（完整）** | **0** |

> **关键收益**：6 区块标准配置下，实机总工作集由 `10.00 GB`（Boot 21）/ `12.95 GB`（修复前进图暴涨）压降至 **`5.70 GiB`**，任务管理器实际内存降至 **`5.65 GiB`（5,780 MB）**，Private Bytes 压至 **`5.96 GiB`**，全部低于 **6.0 GiB**；Java 已用堆降至 **`3.19 GiB`**，同时全量修复 335 张缺失的 Chisel CTM 连接纹理、告示牌渲染崩溃与家具镜子渲染器世界泄漏。

---

## 快速开始（Windows x64）

### 方式一：下载便携整合包（推荐，解压即玩）

1. 解压 `GreedyCraft-1.12.2-Cleanroom-Rust-v1.3.6-Windows-x64.7z`，其中已包含 Java 25。可以从当前源码按下方「构建便携包」生成该文件，已发布的版本可在本仓库 **Releases** 页面查看。
2. 将解压目录放在自己有写入权限的位置。
3. 根据你的电脑配置双击对应入口：

| 启动入口 | 适用机型 | 内存与画质策略 |
| --- | --- | --- |
| **`双击启动-GreedyCraft-1.12.2.bat`**<br>（或 `launch-greedycraft-112.bat`） | 16 GB+ 内存 / 独立显卡 | **标准画质**：6 区块视距、默认关闭光影、法线和高光，保留 16 个材质包与可手动选择的 Complementary 光影，0 级 Mipmap，关闭垂直同步（`maxFps:260`） |
| **`低端机流畅启动-GreedyCraft-112.2.bat`** | 8–16 GB 内存 / 核显或轻薄本 | **低端机流畅档**：`1536M–5G` 紧凑 G1GC（8M Region + 线程/代码缓存封顶）、6 区块视距、关闭光影/法线/高光/Better Foliage 并自动停用 4 个 PBR 材质包、0 级 Mipmap、不限帧率（`maxFps:260`） |
| **`低配稳定60帧-GreedyCraft-1.12.2.bat`** | 想限制帧率的低配玩家 | 与低端机流畅档使用相同的画质和堆设置，上限为 60 FPS。PowerShell 入口使用 `-Profile low60`。 |

**当前 main 的画质切换。** 退出游戏后，在物理内存大于 10.5 GiB 的机器上双击标准启动器即可恢复上次的标准画质。小内存机器会自动应用低配画质和 5 GiB 堆上限，可用 `-Profile balanced` 主动选择标准档。独显玩家可在光影菜单选择内置的 ComplementaryShaders。玩家后来更改的按键、新选材质包和材质包之间的顺序都会保留。

首次进入低配时，启动器会把当时的配置保存在 `instance\game\config-backup-standard\`。旧版安装若仍保留低配特征，升级后会从原备份恢复。手动调整过旧版低配配置的玩家，可以在该目录的四份原配置中找回自己的画质选项。

### 方式二：从 Git 源码克隆运行

克隆本仓库后，安装 **Microsoft OpenJDK 25 LTS**（或 Adoptium Temurin 25 LTS），或将便携包中的 `runtime\java-25` 复制到仓库根目录，即可直接双击 `.bat` 或通过 PowerShell 启动（也可用环境变量 `GC112_JAVA` 指定 `java.exe`）。

---

默认离线玩家名为 `Steve`。双击启动器时可用本机环境变量 `GC112_PLAYER_NAME` 设置自己的名字，命令行 `-PlayerName` 优先。旧存档按离线名生成的 UUID 识别玩家，升级后沿用原玩家名即可继续使用原背包和进度。

### 构建便携包

从独立 Git 仓库运行以下命令。打包器从当前提交导出发行文件，再加入指定的便携运行时，生成单个 7z 和 SHA-256 校验文件。需要 Python 3.8+、Git 和 7-Zip。

```powershell
python .\scripts\package-greedycraft-112.py --runtime D:\GreedyCraft\runtime\java-25 --output D:\GreedyCraft-Releases
```

## 启动器自适应内存档位与高级参数

默认 `-Profile auto` 会探测主机物理内存。标准档取物理内存的一半，四舍五入到整数 GiB，最低 5 GiB，最高 10 GiB。探测失败时标准档使用 5 GiB 上限。

| 本机物理内存 | 自动档位 | 初始堆 / 最大堆 | 默认 GC | G1 Region / 代码缓存 |
| --- | --- | --- | --- | --- |
| ≤ 10.5 GiB 或显式 `-Profile low`、`-Profile low60` | 低配 | `1536M / 5G` | G1GC | `8M` / `160M` |
| > 10.5 GiB | `balanced` | `1536M / 5–10G`（12 / 16 / 32 GiB 主机分别为 6 / 8 / 10G） | G1GC | 最大堆 ≤ 6G 用 `8M`，更高用 `16M` / `192M` |
| > 10.5 GiB 且显式 `-Profile high` | `high` | `4G / 10G` | ZGC（`SoftMaxHeapSize=8192M`） | — |

Boot 27–28 的 6 GiB 工作集记录来自 5G 堆上限的实机配置。可用 `-MaxMem 5G` 在标准画质下复用该内存档。

从 v1.3.3 起，游戏左上角的 RAM 显示「已用堆 / 最大堆 MiB」，百分比与加载画面使用同一上限。均衡档设为 10G 时，若当前已用 5 GiB，会显示约 50%。JVM 会按需申请内存；F3 的 `Allocated` 行显示已申请的堆，Windows 任务管理器的进程内存还包含堆外数据。旧版本左上角的百分比分母是当时已申请的堆，容易在 JVM 仍有扩展空间时接近 100%。

常用 PowerShell 命令行参数：

```powershell
# 预览本机自动选档、GC 与完整 JVM 参数（不启动游戏）
.\scripts\launch-greedycraft-112.ps1 -DryRun

# 指定玩家名与自定义堆大小
.\scripts\launch-greedycraft-112.ps1 -PlayerName Steve -MinMem 2G -MaxMem 8G

# 大内存高配机强制启用 ZGC 10G 档
.\scripts\launch-greedycraft-112.ps1 -Profile high

# 强制低端机模式 / 跳过 Rust 预热 / 追加自定义 JVM 参数
.\scripts\launch-greedycraft-112.ps1 -Profile low -NoPreflight -ExtraJvmArgs @('-XX:+PrintGC')
```

---

## 已修复的核心问题清单

1. **Chisel / CTM 紫黑错误方块与告示牌进图崩溃（v1.3 新增）**：
   - 在 `optirefine-0.3.0-alpha.jar` 新增轻量级 `CtmSpriteBridge`，恢复被 `@WrapMethod` 绕过的 `CTMCoreMethods.onSpriteRegister` 回调，完整恢复全部 **419 张** Chisel `-ctm` 纹理（含 `cautiontape-ctm` 等工业方块）。
   - 修复 `MixinTileEntitySignRenderer.optiRefine$cullDistantSignText` 缺少 `@Slice` 导致阴影通道/远距告示牌误入第 55 行 `DESTROY_STAGES[-1]` 触发 `ArrayIndexOutOfBoundsException` 崩溃的问题，并静态审计了 OptiRefine 全部 9 处 `@Expression` 注入点。
2. **内存占用压破 6 GiB 与堆外泄漏根治（v1.3 深度优化）**：
   - **Cleanroom `foundation-0.22.2.jar` 强缓存释放（-527 MiB 活集）**：通过 `FoundationFileCache` + `FileClassBytes` 在模组加载完成后将 `ActualClassLoader` 强引用的 `.class` 字节数组缓存转为弱引用，并清理 `CustomLoadingScreen` 启动后残留（-30 MiB）。
   - **区块渲染缓冲池封顶 & 家具镜子世界泄漏修复（-3.82 GiB 堆外直接内存）**：在 OptiRefine 中限制 `ChunkRenderDispatcher` 自动预算上限为 10（单渲染器 `2,010 MiB -> 110 MiB`），并修补 `furniture-6.3.1-1.12.2.jar` 使镜子渲染器延迟绑定且退图时完整卸载 `WorldClient` 与 GL 纹理（彻底消除双渲染器 `42` 线程 / `4,020 MiB` 堆外直接内存暴涨）。
   - **CQR 235 万对象预加载清理 & JVM 精调**：关闭 `cqrepoured.cfg` 激进结构预解码（消除 `2,358,759` 个常驻 `BlockInfo`）；默认 6 区块配置使用 `-Xms1536M -Xmx5G`、`-XX:MaxDirectMemorySize=1024M`、`-XX:+ExplicitGCInvokesConcurrent` 与紧缩 `Min/MaxHeapFreeRatio=5/15`；下调 `concheckrmd.cfg` 硬门槛至 `4096 MB`、关闭全局 `FPS Reducer` 切出锁 5 帧；Boot 27 实测任务管理器内存压至 **`5.65 GiB`**。
   - 提升 `ChunkGenLimiter` 预算（`6 / 20ms`）、优化 OptiFine/StellarCore 区块刷新管线、定向修补 `MAGE-0.2.4.jar` 消除光照图每帧刷屏警告（2,812 条 -> 1 条）。
3. **首页与任务中文乱码**：将全包 34 个 GBK (CP936) 文件无损转为 UTF-8（无 BOM），1,909 个配置文件严格校验 0 失败。
4. **第一人称穿模视角**：默认关闭与 `Mo' Bends` / `Aqua Acrobatics` 冲突的 `RealFirstPerson2`（保留 `F7` 热键开关），并将 `ShoulderSurfing` 默认视角修正为第一人称。
5. **光影选项与 Cleanroom 兼容**：集成 `OptiFine_1.12.2_HD_U_G5` + `OptiRefine 0.3.0-alpha`，禁用冲突的 `SmoothFont` 与 StellarCore `ASMModParserImprovements`，定向修补 Fugue `0.25.5` 适配 `Serene Seasons` 与 `Better Foliage`。
6. **登录脚本报错与进图 25.4 秒卡死**：修复 `patreons.zs` 空值防护；关闭 `MemoryCleaner` 强制 `System.gc()` 并加 `-XX:+DisableExplicitGC`；关闭 `BetterFps` 失效联网检查与冗余 `fastHopper`；禁用 `JEI` 耗时的贴图取色搜索。

详细启动实测、补丁字节码校验与历史变更见 [MIGRATION_LOG.md](MIGRATION_LOG.md)。

---

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `双击启动-GreedyCraft-1.12.2.bat` / `launch-greedycraft-112.bat` | 标准画质自适应内存启动入口 |
| `低端机流畅启动-GreedyCraft-112.2.bat` | 低端机流畅档一键启动入口 |
| `低配稳定60帧-GreedyCraft-1.12.2.bat` | 低端机画质、60 FPS 上限 |
| `scripts/launch-greedycraft-112.ps1` | 便携 PowerShell 核心启动器（支持 `-Profile` / `-GC` / `-DryRun` / `-ExtraJvmArgs`） |
| `bin/` | 预编译 Rust 预热工具 `gc112-preflight.exe` 与原生库 `gc112_native.dll` |
| `crates/gc112-native/` | 原创 MIT 许可 Rust 源码 |
| `patches/` | 原创 MIT 许可 Java 兼容桥源码（如 `gson-legacy-types`） |
| `instance/` | Cleanroom `0.7.16-alpha` 核心、545+ 模组、配置、ZenScript、材质与光影 |
| `runtime/java-25/`（仅 Release 便携包内置） | 便携 Microsoft OpenJDK 25.0.5.1 LTS，解压即玩 |

---

## 致谢与许可说明

- 本项目基于 **TCreopargh** 创作的 [**GreedyCraft**](https://www.curseforge.com/minecraft/modpacks/greedycraft)（CC BY-NC-ND 4.0）以及 **CleanroomMC**、**OptiFine**、**OptiRefine**、**StellarCore**、**Alfheim**、**Fugue**、**FoamFix** 等上游社区开源/免费项目构建，仅用于非商业个人游玩、学习与社区技术交流。
- 本仓库中原创的 Rust 工具代码（`crates/gc112-native`）、启动脚本（`scripts/`、`*.bat`）与轻量兼容补丁源码（`patches/`）采用 **MIT License** 开源；所有第三方模组、材质、光影与运行库均归各自原作者所有，并遵循其原始许可协议。
- 如有版权方或模组作者认为本仓库包含不应分发的文件，请提交 Issue，我们将第一时间响应处理。
