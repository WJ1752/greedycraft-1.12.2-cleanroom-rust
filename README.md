# GreedyCraft 1.12.2 Cleanroom + Java 25 + Rust 加速优化版 (v1.3)

[![Minecraft](https://img.shields.io/badge/Minecraft-1.12.2-62B47A?style=flat-square)](https://www.minecraft.net/)
[![Cleanroom](https://img.shields.io/badge/Cleanroom-0.7.16--alpha-4C9AFF?style=flat-square)](https://github.com/CleanroomMC/Cleanroom)
[![Java](https://img.shields.io/badge/Java-25%20LTS-ED8B00?style=flat-square)](https://learn.microsoft.com/java/openjdk/)
[![Rust](https://img.shields.io/badge/Rust-gc112--native-DEA584?style=flat-square)](#目录结构)
[![License](https://img.shields.io/badge/Original%20Code-MIT-blue?style=flat-square)](#致谢与许可说明)

基于 **GreedyCraft 1.35.2.118.0-fix（Minecraft 1.12.2 / 545+ 模组）** 深度迁移至 **Cleanroom + Java 25 LTS + Rust 原生预热加速** 的完整优化发行版，重点解决原版 Java 8 启动慢、内存占用高、区块加载滞后、光影/CTM 贴图异常与常见崩溃问题，并提供**标准画质 / 低端机流畅双启动方案**。

---

## 核心特性

- **现代底层引擎**：**Cleanroom `0.7.16-alpha`** + **Microsoft OpenJDK 25.0.5.1 LTS** + **Fugue `0.25.5`** + **Scalar `2.11.1`** + **ConfigAnytime `3.0`**
- **Rust 启动前预热（`gc112-native`）**：多线程预读全部 536 个模组 JAR 与 151 个脚本（约 640 MB），仅需 ~1.35 秒即可完成坏包/阻断预检并预热系统页缓存
- **完整光影与连接纹理支持**：**OptiFine `1.12.2 HD U G5`** + **OptiRefine `0.3.0-alpha`（含自研 `CtmSpriteBridge` 补丁）**，保留完整光影菜单（内置 `ComplementaryShaders_v4.0.2.zip`）并完整恢复 Chisel/CTM 419 张连接纹理
- **内存与区块加载双优化**：
  - 按主机物理内存自动选择堆大小与 GC（Java 25 G1GC + 紧凑对象头 `UseCompactObjectHeaders` + 压缩对象指针 + 字符串去重 + 线程/代码缓存/元数据区原生内存封顶 + 周期性堆归还）
  - 放开 `ChunkGenLimiter` 区块生成节流、优化 OptiFine/StellarCore/ChunkAnimator 区块刷新管线，消除高速移动时的虚空空洞
  - **全档位不锁帧**（`maxFps:260`、`enableVsync:false`）
- **低端机开箱即用**：独立 `低端机流畅启动-GreedyCraft-112.2.bat` 一键关闭光影、Better Foliage、PBR 法线/高光贴图与 4 个无用 PBR 材质包，首次运行自动备份标准配置，随时可无损还原

---

## 实测性能演进（Boot 13 → Boot 23）

测试环境参考：Windows x64 / i7-12700F / 32 GiB RAM / RTX 3070 Ti（545+ 模组，实机启动至自定义主菜单）。

| 阶段 / 配置 | 启动耗时（至主菜单 / Surge） | Java 堆（已用 / 已提交） | Windows 工作集 / 任务管理器内存 | Chisel `-ctm` 纹理 | 新增崩溃 |
| --- | --- | --- | --- | ---: | ---: |
| **Boot 13**（迁移初期基线） | `~417 s`（17 阶段 `417.8 s`） | 进图 `6,786 MiB` (83%) | — | 84（缺失） | 0 |
| **Boot 17**（ZGC + StellarCore） | `~302 s`（17 阶段 `276.8 s`） | `5,458 / 7,322 MiB` | `10.26 GB`（TM 仅计入部分共享堆） | 84（缺失） | 0 |
| **Boot 21**（G1GC 7G 标准光影） | `~254 s`（Surge `237.0 s`） | `5,078 / 7,168 MiB` | `10.00 GB`（Private `12.07 GB`） | 84（缺失） | 0 |
| **Boot 22**（CTM 修复 + low 6G + NMT） | `~197 s`（Surge `186.4 s`） | `3,954 / 4,960 MiB` | `7.55 GB` / TM **`7.48 GB`** | **419（完整）** | 0 |
| **Boot 23（v1.3 终验 · low 6G）** | **`~197 s`（Surge `184.8 s`）** | **`4,617 / 5,008 MiB`** | **`7.48 GB` / TM `7.41 GB`（6.90 GiB）** | **419（完整）** | **0** |

> **关键收益**：相对迁移初期基线启动提速 **52%（缩短约 220 秒）**；相比 Boot 21，v1.3 低端机配置总工作集再降 **2.52 GB（-25.2%）**，Private Bytes 降 **4.32 GB（-35.8%）**，任务管理器实际占用压至 **6.90 GiB**，同时全量修复了 335 张缺失的 Chisel CTM 连接纹理。

---

## 快速开始（Windows x64）

### 方式一：下载便携整合包（推荐，解压即玩）

1. 前往本仓库 **Releases** 页面下载最新 `GreedyCraft-1.12.2-Cleanroom-Rust-v1.3-Windows-x64.7z`（内置便携 Java 25.0.5.1 LTS，无需额外配置 Java）。
2. 解压至**短英文/常见路径**（避免放进系统受保护目录）。
3. 根据你的电脑配置双击对应入口：

| 启动入口 | 适用机型 | 内存与画质策略 |
| --- | --- | --- |
| **`双击启动-GreedyCraft-1.12.2.bat`**<br>（或 `launch-greedycraft-112.bat`） | 16 GB+ 内存 / 独立显卡 | **标准画质**：6 区块视距、保留 `ComplementaryShaders_v4.0.2` 光影与 16 个完整材质包（含 PBR）、2 级 Mipmap、不限帧率（`maxFps:260`）、按本机内存自动选堆 |
| **`低端机流畅启动-GreedyCraft-112.2.bat`** | 8–16 GB 内存 / 核显或轻薄本 | **低端机流畅档**：`2G–5G/6G` 紧凑 G1GC（8M Region + 线程/代码缓存封顶）、5 区块视距、关闭光影/法线/高光/Better Foliage 并自动停用 4 个 PBR 材质包、0 级 Mipmap、不限帧率（`maxFps:260`） |

> **如何从低端机画质还原回标准画质？**  
> 首次运行低端机启动器时，脚本会自动将原始 `options.txt`、`optionsof.txt`、`optionsshaders.txt` 和 `config\betterfoliage.cfg` 备份到 `instance\game\config-backup-standard\`。退出游戏后把该目录内的文件按原结构覆盖回 `instance\game\`，再双击标准启动器即可完整恢复光影与 PBR 材质包。

### 方式二：从 Git 源码克隆运行

克隆本仓库后，安装 **Microsoft OpenJDK 25 LTS**（或 Adoptium Temurin 25 LTS），或将便携包中的 `runtime\java-25` 复制到仓库根目录，即可直接双击 `.bat` 或通过 PowerShell 启动（也可用环境变量 `GC112_JAVA` 指定 `java.exe`）。

---

## 启动器自适应内存档位与高级参数

默认 `-Profile auto` 会自动探测主机物理内存（读取失败时按 16 GiB 回退）：

| 本机物理内存 | 自动档位 | 初始堆 / 最大堆 | 默认 GC | G1 Region / 代码缓存 |
| --- | --- | --- | --- | --- |
| ≤ 10.5 GiB | `low` | `2G / 5G` | G1GC | `8M` / `160M` |
| > 10.5 – 14.5 GiB | `balanced` | `2G / 6G` | G1GC | `8M` / `192M` |
| > 14.5 – 20.5 GiB | `balanced` | `2G / 7G` | G1GC | `16M` / `192M` |
| > 20.5 GiB | `balanced` | `3G / 8G` | G1GC | `16M` / `192M` |
| 显式 `-Profile low`（> 10.5 GiB 机） | `low` | `2G / 6G` | G1GC | `8M` / `160M` |
| 显式 `-Profile high` | `high` | `4G / 10G` | ZGC（`SoftMaxHeapSize=8192M`） | — |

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

1. **Chisel / CTM 紫黑错误方块与纯黑方块（v1.3 新增）**：
   - 定位 `optirefine-0.3.0-alpha.jar` 的 `MixinTextureMap.optiRefine$registerSprite` 用 `@WrapMethod` 接管了 `TextureMap.registerSprite` 却未调用原方法，导致 `CTMTransformer` 注入的 `CTMCoreMethods.onSpriteRegister` 被完全跳过，335 张依赖 `.png.mcmeta` 注册的 `-ctm` 纹理缺失。
   - 在 `optirefine-0.3.0-alpha.jar` 中新增轻量级 `CtmSpriteBridge`（缓存 `MethodHandle`、兼容无 CTM 环境），完整恢复全部 **419 张** Chisel `-ctm` 纹理（含 `cautiontape-ctm` 等工业方块）。
2. **内存占用过高与区块加载虚空空洞（v1.3 优化）**：
   - 将 `chunkgenlimit.cfg` 由 `chunksPerTick=2 / 5ms` 提升至 `6 / 20ms`，启用 OptiFine 动态区块刷新并关闭延迟/平滑世界节流与 StellarCore 强制推迟更新，缩短 `ChunkAnimator` 动画时长（`800ms -> 250ms`）并关闭玩家周围动画。
   - 默认改用 Java 25 G1GC + 紧凑对象头，并针对高核 CPU 限制 `CICompilerCount`、`ParallelGCThreads`、`ConcGCThreads`、`G1ConcRefinementThreads`、`ReservedCodeCacheSize` 与 `Min/MaxHeapFreeRatio`、`G1PeriodicGCInterval`，实测主菜单任务管理器内存由 `10.0 GB` 压降至 **`6.90 GiB`**。
   - 定向修补 `MAGE-0.2.4.jar` 的 `LightmapUpdateHook`，消除进图每帧刷屏的 `Non-standard lightmap size found: 768` 警告（从 4 分钟 2,812 条降至 1 条）。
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
