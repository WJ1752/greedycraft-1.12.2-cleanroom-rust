# GreedyCraft 1.12.2 Cleanroom + Rust 加速优化版（私有完整归档）

> **隐私与许可声明｜请保持本仓库 Private，禁止公开发布。** 本仓库包含 `TCreopargh/GreedyCraft`（CC BY-NC-ND 4.0）第三方整合包资源、Minecraft 1.12.2 运行库与官方 OptiFine HD U G5，仅供个人私有备份与自用。仓库中的原创 Rust 代码（`crates/gc112-native`）、Java Gson 兼容桥（`patches/gson-legacy-types`）及启动脚本采用 MIT 许可；第三方模组与资产沿用各自原许可。

本仓库是 **GreedyCraft 1.35.2.118.0-fix（Minecraft 1.12.2）** 经深度现代化迁移与调优后的完整可运行版本：
- **底层引擎**：**Cleanroom `0.7.16-alpha`** + **Microsoft OpenJDK Java 25.0.5.1 LTS** + **Fugue `0.25.5`（含 OptiRefine 定向修复）** + **Scalar `2.11.1`** + **ConfigAnytime `3.0`**
- **光影与渲染**：**OptiFine `1.12.2 HD U G5`** + **OptiRefine `0.3.0-alpha`**（Mixin 兼容桥，保留完整光影选项并已实机加载 `ComplementaryShaders_v4.0.2.zip`）
- **性能与内存加速**：**Rust `gc112-native`**（多线程页缓存预热与包体诊断 CLI + C ABI DLL）+ **StellarCore `1.6.11`**（并行模型烘焙/贴图加载/资源存在缓存/顶点去重）+ **Java 25 紧凑对象头 & ZGC 动态归还参数**

## 实测优化对比（Boot 13 基线 vs Boot 17 验收）

| 指标 | 优化前（Boot 13 / 首次进图） | 优化后（Boot 17 实测） | 变化 |
| --- | ---: | ---: | --- |
| Cleanroom 17 加载阶段总耗时 | `417.833 s` | **`276.841 s`** | **减少 140.992 s（提速 33.74%）** |
| JVM 启动至自定义主菜单 | `~417 s` | **`~302 s`** | **提速约 115 s** |
| ZGC 堆内存占用 | 进图 HUD `6,786 MiB` (83%) | 主菜单 `5,458 → 5,184 MiB`（ZGC 已提交堆主动回落至 `6,586 MiB`，Private Bytes `4.73–4.91 GiB`） | **显著下降且支持自动归还物理内存** |
| Rust 启动前预热 (`gc112-preflight`) | 534 JAR / 151 脚本 | 537 JAR / 151 脚本（`640.4 MB`，`7.21 s`，**0 损坏 / 0 阻断**） | 稳定通过 |
| 新增崩溃报告 | 0 | **0**（正常退出码 `0`） | 稳定通过 |

## 快速启动（Windows x64）

1. **本地便携发行版（自带 `runtime\java-25\`）**：直接解压，双击根目录 **`launch-greedycraft-112.bat`**（或 `双击启动-GreedyCraft-1.12.2.bat`）即可直接启动，无需额外安装 Java。
2. **从本 Git 仓库克隆**：确保已安装 Microsoft OpenJDK / Temurin Java 25 LTS（或将便携版 `runtime\java-25` 放到仓库根目录，或设置环境变量 `GC112_JAVA` 指向 `java.exe`），然后双击 `launch-greedycraft-112.bat`。
3. **PowerShell 常用命令**：

```powershell
# 启动前只做环境与路径自检（不启动游戏）
.\scripts\launch-greedycraft-112.ps1 -DryRun

# 自定义离线玩家名与内存启动（默认 2G 初始 / 8G 上限 / 5G ZGC 软上限）
.\scripts\launch-greedycraft-112.ps1 -PlayerName YourName -MinMem 2G -MaxMem 8G
```

常用参数：`-JavaExe <路径>`、`-NoPreflight`（跳过 Rust 预热）、`-Wait`、`-LogOut <日志路径>`、`-DryRun`。

## 已修复的核心 Bug 清单

1. **首页中文乱码 / 字体 Bug**：将全包检出的 **34 个 GBK (CP936) 文件**（含 `CustomMainMenu/mainmenu.json`、`resources/greedycraft/mainmenu/splashes.txt`、`thaumicjei_itemstack_aspects.json`、28 个 `ChanceCubes` 奖励配置及 3 个历史报告）全部无损转为 **UTF-8（无 BOM）**，1,909 个文件严格 UTF-8 校验 **0 失败**，30 个 JSON 全部解析通过。
2. **进图第一人称躯干穿模视角 Bug**：将 `game/config/rfp2.cfg` 默认 `B:"Enable Mod"` 设为 `false`（消除 `RealFirstPerson2` 与 `Mo' Bends` / `Aqua Acrobatics` 冲突，保留 `F7` 热键按需开关）；将 `game/config/shouldersurfing.cfg` 默认视角修正为 `FIRST_PERSON`。
3. **光影选项缺失**：装入官方 `OptiFine_1.12.2_HD_U_G5.jar` + `optirefine-0.3.0-alpha.jar`，并解决 3 个实测冲突（禁用 `SmoothFont` `.jar.disabled`、关闭 StellarCore `ASMModParserImprovements`、本地定向补丁 Fugue `0.25.5` 适配 Serene Seasons 与 Better Foliage 适配 RenderChunk），Boot 17 实机确认 NVIDIA OpenGL 4.6 与 `ComplementaryShaders_v4.0.2.zip` 正常加载。
4. **隐藏登录脚本崩溃与进图 25.4 秒卡死修复**：
   - 在 `game/scripts/util/patreons.zs` 补齐 `Versioner.getSponsors()` 空值防护，避免网络检查失败中断 `onPlayerLoggedIn.zs`；
   - 关闭 `game/config/memorycleaner.cfg` 强制 GC 并启用 `-XX:+DisableExplicitGC`，消除进图强行 `System.gc()` 导致的 25.4 秒 / 508 ticks 服务器卡死；
   - 关闭 `game/config/betterfps.json` 失效联网检查与和 FoamFix 重叠的 `fastHopper`；
   - 关闭 `game/config/jei/jei.cfg` 耗时的贴图取色搜索（`colorSearchMode=disabled`），并将辅助索引改为前缀触发（保留 `@`/`$`/`%`/`&`/`#` 全功能）。

完整 17 轮排错、哈希与文件清单详见 [MIGRATION_LOG.md](MIGRATION_LOG.md)。

## 目录结构

| 路径 | 用途 |
| --- | --- |
| `launch-greedycraft-112.bat`、`scripts/` | 一键双击入口与便携 PowerShell 启动器（优先使用内置 `runtime\java-25`） |
| `bin/` | 预编译 Rust 启动前预热工具 `gc112-preflight.exe` 与原生库 `gc112_native.dll` |
| `crates/gc112-native/`、`patches/gson-legacy-types/` | 原创 MIT Rust 源码与 Gson 2.14.0 兼容桥源码 |
| `instance/` | 完整 Cleanroom `0.7.16-alpha` + 545+ 模组、配置、脚本、材质、光影与运行库 |
| `runtime/java-25/`（仅本地便携发行包内置） | 便携 Microsoft OpenJDK 25.0.5.1 LTS，解压即玩 |
