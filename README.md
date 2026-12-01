# GreedyCraft 1.12.2 私人备份

> **隐私与许可｜请保持 Private，禁止公开发布。** 本仓库是个人备份，包含 TCreopargh/GreedyCraft 的第三方整合包资源（CC BY-NC-ND 4.0）及 Minecraft 1.12.2 运行库。原创建置脚本、Rust 代码（`crates/gc112-native`）和 Java Gson 桥接代码（`patches/gson-legacy-types`）采用 MIT 许可。第三方内容沿用各自许可。

GreedyCraft 1.35.2.118.0-fix（Minecraft 1.12.2）运行于 **Cleanroom 0.7.16-alpha + Fugue 0.25.5 + Scalar 2.11.1 + Microsoft OpenJDK Java 25 LTS**。Rust 项目 `gc112-native` 提供启动前扫描与预热工具及 DLL。

## 快速启动（Windows x64）

1. 将此私有仓库克隆到本地，等待实例文件复制完整。
2. 安装 Microsoft OpenJDK 或 Temurin Java 25 LTS。需要指定 Java 时，将环境变量 `GC112_JAVA` 设为 `java.exe` 的完整路径，或传入 `-JavaExe`。
3. 双击根目录的 `launch-greedycraft-112.bat`。默认离线玩家名为 `Wj0713`，初始堆为 4G，最大堆为 8G。也可在仓库根目录打开 PowerShell 执行以下命令。

```powershell
# 先检查 Java、实例文件、类路径和预热工具，显示启动参数后退出
.\scripts\launch-greedycraft-112.ps1 -DryRun

# 使用自定义玩家名和内存启动
.\scripts\launch-greedycraft-112.ps1 -PlayerName YourName -MinMem 4G -MaxMem 8G
```

`-NoPreflight` 跳过启动前预热，`-Wait` 等待客户端退出，`-LogOut <路径>` 将标准输出写入指定文件，标准错误写入同路径加 `.stderr.log` 的文件。

## 已验证的启动记录

- **Boot 13** 使用 Microsoft Java 25.0.5.1 并跳过预热。545 个模组已加载，544 个处于活动状态，Scalar 是唯一被配置禁用的容器。启动后 417 秒记录到自定义主菜单初始化事件，JVM 类直方图确认存在 `GuiCustom` 和 `GuiMainMenu` 实例，本次新增崩溃报告 0 份。
- **Boot 08** 的 Rust 预热扫描读取了 534 个 JAR 和 151 个脚本，损坏 JAR 为 0，阻断项为 0。[完整迁移记录](MIGRATION_LOG.md)

## 目录

| 路径 | 用途 |
| --- | --- |
| `launch-greedycraft-112.bat`、`scripts/` | 双击入口与 PowerShell 启动器 |
| `instance/game/` | 游戏工作目录，包含模组、配置、脚本及隔离目录 |
| `instance/classpath.txt`、`instance/libraries/` | 启动类路径清单与运行库 |
| `instance/assets/`、`instance/natives/` | Minecraft 资源与原生库 |
| `bin/` | 预编译的 `gc112-preflight.exe` 和 `gc112_native.dll` |
| `crates/gc112-native/`、`patches/gson-legacy-types/` | Rust 工具与 Java 兼容桥源码 |

## 迁移变更

五个旧 JAR 保存在 `instance/game/mods-quarantine/`。

| 隔离文件 | 原因与处理 |
| --- | --- |
| `[___MixinCompat-0.8___].jar` | 与 Cleanroom 重复注册 Mixin 引导程序 |
| `MixinBootstrap-1.0.5.jar` | 同样重复注册 Mixin 引导程序 |
| `ShoulderSurfing-1.12.2-1.15.1.jar` | 旧版使用无效 ASM 描述符，已升级至 2.9.6 |
| `Sound-Physics-1.12.2-1.0.10-1.jar` | 注入 Entity 的字节码未通过 Java 25 校验 |
| `WorldSelectionAdvanced-1.12.2-02.jar` | 修改 EntityRenderer 时 ASM 栈帧合并失败 |

七处定向兼容修复及各次启动的诊断依据见[迁移日志](MIGRATION_LOG.md)。

1. 在 `forge_early.cfg` 的引导插件黑名单中加入 Performant 和 Entity Culling 的旧转换插件，并移出 Forgelin 和 JustEnoughIDs 的插件，恢复 Kotlin 依赖及方块 ID 扩展。
2. 将 BetterFps 的 `algorithm` 从 `rivens-half` 改为 `vanilla`。
3. 在 Phosphor 配置中设定 `enable_phosphor=false`，跳过失败的光照注入。
4. 在 Fugue 中设定 `Enable Aqua Acrobatics Patch=false`，保留 Aqua Acrobatics 1.3.5。
5. 从 ScalingGUIs 的自定义缩放配置中移除失效的 `net.optifine.gui.GuiChatOF` 项。
6. 将 Gson 旧类型桥加入 `classpath.txt`，为 LibrarianLib 转发类型解析调用，保留 Gson 2.14.0。
7. 将 `cleanroom.cache.root.global` 指向实例内的 `cleanroom-cache`，并启用 `cleanroom.cache.offline=true`，使 Kirino 可离线回退。

## 重建原生工具与 Gson 桥

在仓库根目录用 PowerShell 执行。原生工具需要 Rust 1.90 或更新版本。启动器优先使用 `bin/` 中的预热程序，以下命令将两个发布产物更新到该目录。

```powershell
Push-Location .\crates\gc112-native
try {
    cargo build --release
    if ($LASTEXITCODE -ne 0) { throw 'Rust 构建失败' }
    Copy-Item .\target\release\gc112-preflight.exe, .\target\release\gc112_native.dll ..\..\bin\
} finally {
    Pop-Location
}
```

使用 JDK 25 的 `javac` 和 `jar` 重建 `$Gson$Types.java`。下列命令引用实例自带的 Gson 2.14.0，并更新启动类路径已登记的桥接 JAR。

```powershell
$libs = '.\instance\libraries'
$gson = Get-ChildItem -LiteralPath $libs -Filter 'gson-2.14.0.jar' -Recurse -File | Select-Object -First 1
if (!$gson) { throw '缺少 gson-2.14.0.jar' }
$classes = New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid().ToString()))
javac --release 21 -cp $gson.FullName -d $classes.FullName '.\patches\gson-legacy-types\$Gson$Types.java'
if ($LASTEXITCODE -ne 0) { throw 'Gson 桥编译失败' }
jar --create --file "$libs\greedycraft\gson-legacy-types\gson-legacy-types.jar" -C $classes.FullName .
if ($LASTEXITCODE -ne 0) { throw 'Gson 桥打包失败' }
```
