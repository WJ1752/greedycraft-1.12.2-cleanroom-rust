# GreedyCraft Cleanroom migration log

## v1.3.6 90 秒内启动、开放 8G 堆 / 6 区块 ~6 GiB、区块空洞自愈与光影/帧时间全面根治

- **Foundation `TransformedClassCache` v4 + Java 25 AOT 启动提速**（见 `patches/foundation-classloader-turbo/`）：实现紧凑开放寻址类缓存回放（55,864+ 类）、解包 `$wrapper.` 转换器名、过滤空 Manifest、将 `DirectZipClassReader` 空闲释放阈值调至 120s 防止启动中途关闭 JAR 句柄，并在到达主菜单完成一次启动落盘后暂停游玩期周期全量重写（仅在退出游戏时统一落盘晚加载类），彻底消除游玩期间 255 MB 全量刷盘与全局类加载锁卡顿。21,917 项单元/回归测试 + ASM `BasicVerifier` + JDK 25 `-Xverify:all` 全通。
- **`gc112-resource-fastpath-1.0.jar` 启动/切光影/零报错深度强化**（见 `patches/resource-reload-speedup/`）：
  - 7 项启动快路径（懒加载 `SearchTree`、零正则 `TextFormatting`、CraftTweaker/匠魂工具提示与熔炼匹配快路径、`FolderResourcePack` 文件缓存、OptiFine `ResUtils.collectFilesZIP` 精简缓存、`FMLClientHandler.finishMinecraftLoading` 资源回收）。
  - 切光影防卡死与零拷贝解码：`StbPngDecoder` 复用 `ThreadLocal<byte[]>` 消除 95,000+ 临时字节数组分配；保留 74 条精简 CTM ZIP 路径索引（约 55 KB），切光影 CTM 扫描从 `28,000 ms` 降至 **`18 ms`（1,555× 提速）**；选择性跳过光影重载无关资源监听器（Patchouli/音频/语言/字体等）；在 `Shaders.loadShaderPack` 中泵送窗口消息防止 Windows 未响应。
  - 修复 `StellarCore` 与 `TConstruct` `ModifierModelLoader` 方法名错配（`onResourceManagerReload` vs `func_110549_a` 导致 `stellar_core$cacheLoaded` 未重置、切光影报 31 条 `tconstruct-API`/`conarm` `LoaderException`）；降级 `cyclicmagic` 新玩家首次进服空档误报为 `INFO`；为 `MemoryCleaner` 接入跨维度清理钩子。16,619 项验证（含 16 线程 18,724 次并发重载 0 异常、3,000 张 PNG 像素一致与 8 个保护类逐字节一致）全部通过。
- **区块加载提速、并发安全与 `16×16×16` 空洞自愈**（见 `patches/chunk-turbo/`）：
  - `PlayerChunkMap.tick()` 已生成区块发送上限 `81 → 128`；`ChunkRenderDispatcher` 调整为 **4 个 `Chunk Batcher` 线程 / 8 个 `RegionRenderCacheBuilder`（2:1）**。
  - 为 `ChunkProviderClient` 注入零分配 `StampedLock` 乐观读保护 `Long2ObjectOpenHashMap` 并发读写（6 读 1 写 × 50,000 次压力测试 0 漏读）。
  - 修复 `RenderGlobal.updateChunks` 与 `RenderGlobal.setupTerrain`（近身 `<= 27.7` 格同步重建）清脏顺序竞态（先清脏再提交、拒绝则回滚脏标记）。
  - 修复 `ChunkRenderWorker` 缺邻块静默早退丢重试（补全 `generator.finish()` + 延迟重试并唤醒 `displayListEntitiesDirty`），并内置每 250ms 轮询的轻量不可见空洞自愈器（检测到世界非空但网格为 `DUMMY`/`isEmpty()` 时清理过期 `RenderChunk.chunk` 引用并自动重标刷新，4 秒单区段冷却防空转）。530 方法 ASM `BasicVerifier` + 380 行为断言 + JDK 25 `-Xverify:all` 全通。
- **开放大堆上限、根治 30 秒冻结与 1% Low 平滑**：
  - `scripts/launch-greedycraft-112.ps1`：`balanced` 档在 `>= 20 GiB` 主机开放 `-Xms2048M -Xmx8192M`（`12–20 GiB` 为 `-Xmx6144M`）、`-XX:MaxDirectMemorySize=1024M`，启用 `-XX:+ExplicitGCInvokesConcurrent`，移除 15 秒周期 GC，收紧 `-XX:MaxGCPauseMillis=50`，放宽堆回缩评估至 `45s / 20s`；保留紧缩堆参数确保 6 区块无光影下工作集稳定在 ~6 GiB。
  - `memorycleaner.cfg` 将 `I:forceCleanPercentage` 设为 `100`（解决原模组以已提交堆而非最大堆作分母导致的每 30 秒 2–3 秒 STW 冻结，保留进服/换维度清理）；`optionsof.txt` 关闭 `ofFastMath` 与 `ofChunkUpdatesDynamic`、`ofChunkUpdates:2`、`ofRenderRegions:false`；`dynview.cfg` 放开 `6–16` 视距；平滑 `chunkgenlimit.cfg`（`6 / 12ms`）与 `cqrepoured.cfg`（`8000 / 8ms`）。
- **实机可视窗口验收（RTX 3070 Ti / 31.8 GiB / Windows x64，`-VisibleWindow` 1920×1080，`-Xmx8192M`）**：
  - **启动耗时**：冷基线 `175.6 s` → Wave 17 纪录 **`81.28 s`**（Surge `75.37 s`），Wave 19 全套无卡顿配置实测 **`87.33 s`**（Surge `81.19 s`），均满足 `<= 90 s` 目标；`47,493` 张纹理图集缓存 `48–61 ms` 命中。
  - **报错与烟测**：Wave 19 & Wave 20 全流程验收 `runtime_errors = 0`、`crafttweaker_errors = 0`、`crafttweaker_warnings = 0`、`cleanmix_critical = 0`、`crash_reports = 0`、`chisel_ctm_sprites = 420`、`enderio_alloy_recipes = 1083`、全机械与四维度烟测 **`PASS`**。
  - **帧率、1% Low 与内存**：Wave 19 6 区块全维度烟测中，主世界探索 **559 FPS / P99 `8.08 ms`（124 FPS 1% Low）**、下界 **662 FPS / P99 `7.44 ms`**、末地 **840 FPS / P99 `3.16 ms`**、稳态 **694 FPS / P99 `3.60 ms`（278 FPS 1% Low）** 与 `6.59 ms` tick 锁满 20 TPS；主世界 6 区块无光影工作集 **`6.08–6.09 GiB`**（Wave 18b 紧缩稳态 PrivWS `5.96 GiB`），同时开放 `8,192 MiB` 上限供玩家自由开启光影与 12–16 区块视距。

## v1.3.5 便携模型快照、内嵌图集与 AE2 兼容

- **StellarCore 便携模型指纹与内嵌默认图集布局**（见 `patches/stellarcore-atlas/`）：将目录资源指纹从绝对路径和修改时间改为相对路径、字节长度与 CRC32，并随发行模板附带验证后的 `stellarcore_vanilla_model_cache_ec23b6ee0c3ae775.dat`（23,454 项）与 `stellarcore_blockstate_cache_ec23b6ee0c3ae775.dat`（6,653 项）；在 `StellarCore-1.6.11.jar` 中内嵌经校验的默认图集布局 `gc112-default-atlas.dat`。新路径隔离副本在移除本地 `stellarcore_stitcher_cache_*.dat` 后启动，实测零失效命中上述全部模型与方块状态快照，并命中内嵌布局以 `284 ms` 完成全部 `47,472` 张纹理拼接（`cached + 0 extra`）。在 RTX 3070 Ti / 31.8 GiB 主机上，可见窗口入口到主菜单计时降至 **152.961–168.525 秒**（仍待独立重启冷启动复测）。
- **AE2 方向同步与空间 IO 修复**（见 `patches/ae2-orientation/`）：修补 `appliedenergistics2-rv6-stable-7.jar` 的 `AEBaseTile.writeToStream`，改为调用已有的 `getUp()` / `getForward()` 避免新建 Sky Stone Chest 同步时因空字段抛出异常；在 `instance/game/config/stellar_core.cfg` 中设置 `B:ChunkTileEntityMapImprovements=false`，满足 AE2 rv6 空间 IO 对原版 Chunk `HashMap` 的要求。
- **启动器与打包发布加固**：`scripts/launch-greedycraft-112.ps1` 增加 `-VisibleWindow` 与 `sun.net.client.defaultConnectTimeout=2000` / `defaultReadTimeout=2000` 防止老模组无超时联网阻塞，并修正 PowerShell 5.1 `-Wait` 退出码返回；`scripts/package-greedycraft-112.py` 与 `.github/workflows/release.yml` 增加 514 生产模组完整性检查、内嵌图集 SHA-256 校验与固定提交 SHA 归档。
- **静态与实机功能结构验收**：514 个生产模组及快照通过静态二进制审计（`benchmarks/mixed-factory/results/static-binaries-2026-12-05.json`）。在 05–07 轮 192 项（188 PASS）基础上，本版在全新可见隔离实例对 49 项增量/复测队列（含新接入的 `LogisticsCoverage` 6 项）完成实机运行（`benchmarks/mixed-factory/results/v1.3.5-targeted-qa.json`，退出码 0，`SUITES_FINISHED` 与 `END` 完整，`JEI_SEARCH` PASS），取得 **32 PASS / 17 FAIL**；剩余 17 项为新探针夹具或待补充验证项（见 `benchmarks/mixed-factory/结构验收清单.md`），其中 `patches/customloadingscreen-race/PatchTextFontPreload.java` 仅作为静态校验过的候选源码保留，本版未改动 `CustomLoadingScreen` 生产 JAR。

## v1.3.4 客户端启动

在 Windows x64、31.8 GiB 内存、RTX 3070 Ti 的同一台主机上，标准画质使用 16 个材质包、默认关闭光影，并复用上次生成的图集。计时从启动入口到游戏主菜单首次响应客户端 tick，包含 Java 探测和 Rust 预检。v1.3.3 基线为 189.986 秒。v1.3.4 候选较快的一轮为 176.510 秒，相差 13.476 秒（约 7.1%）。

相同生产补丁在本机负载较重的一轮为 250.254 秒。该轮随后进入存档期间，一次采样显示可用物理内存 2.6 GiB，F 盘 I/O 延迟 166 ms。该采样描述进档时的机器状态，无法单独量化此前菜单启动的延迟来源。已有一次热启动进入三分钟内，两次样本均超过一分钟。冷启动、首次解包和进入存档要单独计时。验收探针仅安装在测试副本。

完整功能验收来自 250.254 秒的样本。既有存档从菜单到玩家出现用时 237.923 秒。进入世界后 JEI 资源路径搜索 `&diamond` 命中原版钻石，图集保有全部 420 项参考 Chisel 连接纹理，Ender IO 向 JEI 注册了 1,083 条合金炉配方。40 座多方块生产测试走完堵塞与恢复阶段，实际产出通过验收，客户端正常退出（退出码 0）。176.510 秒的较快样本用于菜单计时。

- OptiFine 仅为需要的资源包构造默认连接纹理路径。OptiRefine 在当前图集加载期间复用 StellarCore 的 ZIP 条目索引筛选资源包，保留覆盖优先级，并在加载结束时释放索引作用域。
- FoamFix 保留模型去重，每处理 256 个模型更新一次进度。启动器默认将文件日志级别设为 INFO，普通窗口输出设为 WARN。使用 `-LogOut` 时保留标准输出的 INFO，通过 `-ExtraJvmArgs` 可恢复 DEBUG 或 TRACE 调试。
- JEI 写入搜索树时已保证物品索引单调递增。添加引用时现在只比较该节点的最后一项，搜索和重载沿用现有逻辑。36,000 次插入和 297 个不同查询的定向对照结果一致。
- 匠魂对 Mantle 内置组合配方检查单个熔化输入时，按有效槽位数、物品和 NBT 判定，省去为每次尝试创建的集合。自定义匹配器、矿辞和配方顺序沿用原路径。定向测试中 5,593 组单栈组合的结果一致。

## v1.3.3 跑图、基地渲染与进图

* **区块读盘。** ChunkGenLimiter 在 Forge 异步读盘完成后，从生成等待队列取出该条目。发送队列继续负责丰富检查、发包和观察者事件。每 tick 最多生成 6 块、20 ms 的时间预算沿用上一版。用实际 `PlayerChunkMap.tick` 的生成与发送循环测试 177 个混合请求、60 tick，队列访问从 9,788 次降至 238 次，两版逐 tick 发送轨迹一致，均生成 14 块、发出 176 块。
* **基地渲染。** Storage Drawers 对无物品可画的空抽屉和隐藏抽屉，提前跳过邻面光照查询和 GL 设置。有封条、指示灯、锁定物品图标或特殊槽位的抽屉沿用原绘制路径。重复的大库存数字复用同一语言下的显示文本。240 组显示状态和 400 组数字格式对照通过。
* **多方块配方。** Modular Machinery 1.11.1 现在一次遍历输入输出组件，减少每项需求创建 Stream 和临时列表的开销，每次仍调用原有效性判断并应用原有标签优先级。整合包的恒钢熔炉注册了 512 个配方变体。在 512 个候选、每个 10 项需求、12 个组件的独立对照中，两版各执行 61,440 次判断，选择结果相同；该段线程分配从 2,208,168 降至 549,288 字节。此项使用独立 Forge 补丁，保留 Modular Machinery 原始签名。
* **60 FPS 低配档。** `-Profile low60` 复用现有低配画质、G1 和 5 GiB 默认堆上限。普通低配继续使用游戏的不限帧设置。Windows PowerShell 5.1 验证覆盖两个低配档和标准档往返、旧备份、保留手改帧率、原配置没有帧率项及重复启动。
* **ProjectE。** EMC 仍在每次加载时按当前配方计算。分母为一的整数约分、单位数量换算和整数取整省去部分大数运算。两版对 1,760 组算术输入和三个连续计算的配方图逐项核对；同一进程改变配方及基础 EMC 后得到 21,001 项，换回原输入恢复为 21,000 项。
* **内存显示。** 自定义加载界面原先以最大堆为分母，游戏内 InGameInfoXML 却以当前已提交的堆为分母。现统一使用模组已有的 `memmax`，并显示已用及上限 MiB。均衡档在存档内实采为上限 10,240 MiB、已提交 4,480 MiB、已用 4,169 MiB。旧 HUD 此时会显示 93%，修复后为 41%。
* **启动等待。** AbyssalCraft 在线读取支持者名单时，连接和读取分别限时 750 ms，启动主线程最多等待 1,200 ms。可达时采用在线名单，失败时使用模组内置章节。独立 Forge 加载补丁保留了模组原有签名。本地回环服务验证覆盖成功、慢响应、拒绝连接和阻塞解析。

### 启动计时

在同一台 31.8 GiB、RTX 3070 Ti 的 Windows 主机上，异常 v1.3.2 样本的 Surge 加载计时为 425.56 秒。该次测试在同一磁盘上并发解压了另一份整包。调试日志显示 Forge 配方注册一段耗时 67 秒；随后隔离运行时该段为 3 秒，修复版的 Surge 计时为 253.57 秒。两次均开启相同的 Complementary 光影，冷图集拼接分别耗时 11.88 和 10.57 秒。同一 v1.3.2 再次单独启动，Surge 为 225.27 秒。Surge 从游戏进程内部计时，启动器的 Java 探测、Rust 预检和其余 JVM 启动开销另计。此次测试无法单独量化磁盘竞争对玩家机器启动时间的影响。

### 低配 60 FPS

该主机在 1920×1080、无光影、低配 5 GiB 档进入 BoP 存档，采样时游戏堆已用 3,621 MiB，已提交 4,016 MiB，上限 5,120 MiB。使用同一个进程，预热同一条已生成的 256 格往返路线后，依次使用不限帧、60、60、不限帧重走路线，每段约 12.8 秒。60 档两次平均帧间隔为 16.43 / 16.67 ms，P99 为 25.37 / 23.84 ms；不限帧两次平均为 1.69 / 1.53 ms，P99 为 5.45 / 5.10 ms。四段超过 50 ms 的长帧都是零。该结果验证了帧率上限；这台独显主机的结果不能推算出 8 GiB 核显机器会减少多少长帧。

### 跑图、转镜头与进图首分钟

均衡档使用同一 BoP 存档的两个独立副本、6 区块视距、1080p 和 Complementary v4.0.2。探针按固定步长飞出 768 格并折返，停稳后观看或扫过 128 个四格抽屉，随后传送到新位置。客户端读到 96 个有物品的抽屉，其中 32 个启用了隐藏显示。下表是这一轮的客户端帧间隔。

| 场景 | v1.3.2 P99 | 修复后 P99 | 超过 50 ms 的帧数，前 / 后 |
| --- | ---: | ---: | ---: |
| 进图首分钟 | 24.17 ms | 24.10 ms | 16 / 15 |
| 首次探索 | 13.89 ms | 13.80 ms | 2 / 1 |
| 原路折返 | 10.36 ms | 12.29 ms | 1 / 5 |
| 面向抽屉墙 | 13.02 ms | 14.46 ms | 0 / 0 |
| 墙面来回转镜头 | 10.26 ms | 12.88 ms | 0 / 0 |

首次探索时，玩家周围 5×5 区块抽样的未到达数为 49/3575 和 55/3825，远端等待结束的最后一次抽查均为 25/25 已到达；返回基地等待结束亦为 25/25。此指标只验证客户端已收到的数据。进图首分钟仍有 4.63 秒和 4.29 秒的最慢帧。独立队列与渲染操作的节省没有在所有场景转换成实测帧时间改善。

### 真实多方块混合工厂

基地跨多个区块，包含 12 台匠魂冶炼炉、8 台豆浆机、8 台合金分解机、4 台异钢熔炉、4 台恒钢熔炉和 4 座 Extreme Reactors 反应堆，另有 6 台磨粉机和 4 台红石炉。工厂实际使用漏斗、物品分配器、箱子、Mekanism 机械管和 OpenBlocks 储罐输送产物。一部分原料、水及 FE 由探针通过机器接口供给；所有成品经过整合包注册的配方。四座反应堆通过电力端口驱动相邻的红石炉，恒钢熔炉只使用上游运来的异钢。测试存档已解锁相应阶段。

成型后空转 300 tick，再工作 1,800 tick。前 600 tick 定点观察，随后 600 tick 穿行厂区，其后 240 tick 锁住部分出料口，最后 360 tick 解除堵塞。两个版本均实际收到了铁粉、铁块、玻璃和恒钢锭。各台机器还检查在制品、燃料或电力消耗与末端产物。场景和运行入口见 [混合工厂基准](https://github.com/WJ1752/greedycraft-1.12.2-cleanroom-rust/tree/main/benchmarks/mixed-factory)。

首次对照中，修复版首走厂区时服务器 tick P99 达到 206.06 ms；原版使用修正排料管后的第二次绕行，P99 为 15.06 ms。初始存档在路线连同视距的 269 个区块中缺少 45 个，两版走完后均已有 269 个。两次近景抽查均为 0/3750 缺块。修复版步行窗口的 16 秒里，Recurrent Complex 的服务端日志记录了 99 次结构生成；原版第二次绕行对应窗口没有该记录。为区分新地区生成与已有工厂生产，将走过同一路线的整份存档逐字复制给两版，重建机器后作对照。

第一组独立进程的真实 EMC 清单分别有 11,932 / 11,933 项，11,931 个共有条目中 11,930 个数值相等。一个林业物品的数值及三个物品是否入表有差异，同一原版 JAR 的不同进程也出现这些变化。可选实包配方图导出触及诊断限额；可确定的同输入逐值比较来自上面的 21,000 项配方图。两份逐字相同存档起跑时，两版注册的 11,934 个键全部相同，其中 11,933 个 EMC 值一致。唯一差异仍是 Forestry 的 genetic_filter（8,840 / 8,864）。本次映射耗时 4.127 / 4.285 秒，菜单至玩家出现为 34.45 / 32.46 秒。实际发布配置采用动态 EMC 计算。

**同一预生成存档的结果。** 两份起跑存档的文件名及内容 SHA-256 均为 `597efdd3279dec2aa79e1d404889a11cd76ab1754f21b84c832e3655516dd119`。每次都在副本的同一片空域清理并重建工厂。图形、JVM 参数、机器配方、供料程序和镜头路线相同。

| 阶段 | v1.3.2 服务器 tick P99 | v1.3.3 服务器 tick P99 | v1.3.2 客户端帧 P99 | v1.3.3 客户端帧 P99 |
| --- | ---: | ---: | ---: | ---: |
| 空转 | 59.56 ms | 42.78 ms | 14.03 ms | 10.47 ms |
| 定点生产 | 19.54 ms | 20.22 ms | 15.82 ms | 12.36 ms |
| 穿行厂区 | 21.24 ms | 20.20 ms | 17.12 ms | 15.33 ms |
| 部分输出堵塞 | 14.60 ms | 8.80 ms | 16.14 ms | 13.32 ms |
| 解除堵塞 | 40.76 ms | 31.16 ms | 14.40 ms | 11.91 ms |

两版 1,800 个生产 tick 的入箱量均为 78 铁粉、18 铁块、64 玻璃和 48 恒钢锭；上游总产 192 个异钢锭，其中 8 个被恒钢炉实际消耗。外部储罐分别收到 1,416,000 mB 豆浆、444,000 mB 水和 444,000 mB 岩浆。四座反应堆共发出约 352.5 万 RF。解堵后六台磨粉机成品箱合计又收到 36 粉。两版的生产窗口分别出现 1 / 2 个超过 50 ms 的客户端长帧。本轮用于描述这台主机的单人集成服，未测多人并发或数小时运行时的增长。完整阶段样本汇总和逐台收支见[原始验收读数](https://github.com/WJ1752/greedycraft-1.12.2-cleanroom-rust/blob/main/benchmarks/mixed-factory/results/v1.3.3.json)。

## v1.3.2 后期机器与管道

Thermal Expansion 5.5.7.1 的空闲机器原本一起按世界时间检查进出货和配方。对于忽略红石控制的机器，现按方块位置分配检查时刻；进出货仍每 32 tick 一次，开工条件仍每 4 tick 检查一次，碰到同一时刻仍先推拉再检查配方。活动机器完成一件物品时仍立即输出和补货。高、低电平控制沿用原时钟，避免改变窄脉冲触发条件。首次取料的时刻会随位置变化。

Mekanism 9.8.3.390 的机械管和加压管现在读取实时拉取面列表后再决定是否扫描相邻容器。纯中继段每 tick 继续更新管内流体或气体的共享状态；有拉取面的管段使用原顺序、速率和能力查询处理当前邻居。

| 定向对照 | 原版 | 修复后 |
| --- | ---: | ---: |
| 16×16 空闲机器，单 tick 最多检查配方的机器数 | 256 | 65 |
| 同一阵列，单 tick 最多检查进出货的机器数 | 256 | 11 |
| 512 根流体和气体管，64 根有拉取面，每轮邻居查询 | 3,072 | 384 |
| 同一组管道，独立调用管道 tick 的耗时 | 23.99 µs/轮 | 10.03 µs/轮 |

机器对照覆盖直线、多层、负坐标及 2,048 组红石脉冲时序。管道对照使用真实 Mekanism 更新方法和可计数的模拟端点。两版各执行 1,024,000 次共享状态更新，累计传送 512,000 单位流体、640,000 单位气体，源端扣除量与收端一致。定向对照也覆盖了改侧、替换相邻容器和断开连接。

**整包进图对照。** 两次运行使用同一 BoP 存档的独立副本，Java 25 均衡档，最大堆 10 GiB。在玩家所在区块按 16×16 放置 256 台红石炉，每台上下各连一个投掷器作为库存。预热 256 tick，向其中 8 台各投放 6 份砂，再测量集成服连续 1,024 个 tick。

| 整服 tick 耗时 | v1.3.1 | v1.3.2 |
| --- | ---: | ---: |
| 平均 | 9.87 ms | 7.04 ms |
| P95 | 11.59 ms | 10.10 ms |
| P99 | 33.92 ms | 16.86 ms |

两次均有 256 台机器留在世界中，48 块玻璃全部自动送入下方容器，总耗能均为 96,000 RF。修复版还在世界里放置了两段机械管与两段加压管，32 tick 后四段仍在更新。整服数据来自一轮前后对照，包含其他模组、世界更新与 JVM 开销。基线最慢的一次 tick 为 1,211 ms，发生在世界时间模 32 余 25 时，无法单独归因于机器轮询。

维护补丁见 `patches/PatchThermalIdlePolling.java`、`patches/PatchMekanismPullScan.java`。两者复用 `JeiFoamPatchIO`。已安装 v1.3.1 的玩家可在关闭客户端及服务器后，从新包替换 `instance/game/mods` 中同名的 ThermalExpansion 和 Mekanism 主 JAR。便携包构建现用 UTF-8 ZIP 路径从 Git 导出，修复部分 Windows 环境下两个中文启动入口和三份光影说明文件的文件名乱码。

## v1.3.1 双档进图验收（2026-12-03）

从发行仓导出的文件首次用低配档进入 BoP 测试世界后，区块构建线程在 Better Foliage 的 `renderWorldBlock` 收到了空的 `blockAccess`。发行仓误用了同名 Boot 16 JAR。现已换回 Boot 29 验收件（SHA-256 `0cbb4729eb3d7547fa6b5db06dd39433d36e903bec60095967bcd8161c7805f3`），本地及 CI 打包都会检查修复所需的 Mixin 描述文件和类。StellarCore 对 Ender IO 合金索引的注入目标在本包的 5.2.66 中不存在，现已关闭该项。两个档位都成功向 JEI 注册了 1,083 条合金炉配方。

启动器依据最终选中的档位应用画质。低配启动前记录当前标准设置，切回时恢复托管选项与 PBR 材质包，保留用户按键、普通材质包的新选择和顺序。切换影响图集的选项时会清除旧的 vanilla 拼图缓存。Windows PowerShell 5.1 入口通过了低配往返、重复启动、旧版备份迁移和模拟 8/16 GiB 自动选档检查。

两档依次运行于同一台 RTX 3070 Ti、31.8 GiB 主机。使用 Java 25、6 区块视距、854×480 窗口和同一既有 BoP 存档的独立副本。临时 Forge 探针在玩家进入世界 20 秒后记录 30 秒定点画面的渲染帧间隔与集成服 tick 开始到结束的耗时。探针仅在验收副本中启用。

| 实测档位 | JVM 到主菜单 | 主菜单到出现玩家 | 帧间隔 P95 / P99 | 服务端 tick P95 / P99 |
| --- | ---: | ---: | ---: | ---: |
| 低配，5 GiB 堆上限，光影关闭 | 238.0 秒 | 35.6 秒 | 2.79 / 6.90 ms | 10.66 / 18.65 ms |
| 标准，10 GiB 堆上限，16 个材质包，Complementary v4.0.2 | 199.3 秒 | 32.5 秒 | 8.73 / 11.50 ms | 11.75 / 19.43 ms |

两个修复后进程都正常退出，区块渲染崩溃与合金索引注入失败均未再出现。低配与标准各取得 600 个 tick 样本。进图初期，集成服仍各有最高约 2.45 秒、5.57 秒的落后记录。两次启动的缓存条件有差异，启动数字仅记录本次运行。8 GiB 核显真机、1080p 跑图和后期自动化基地尚待独立测量。可用包内 Sampler 的帧时间图与 `/sampler tps` 区分客户端长帧和服务端负载，再按对应调用栈调整区块生成或机器更新。

## Instance preparation

Robocopy copied all 7,005 files in the supplied overrides directory with zero failures. The source pack has 510 top-level mod JARs, nine cached dependency JARs under mods/memory_repo, and 151 ZenScript files. The source manifest identifies GreedyCraft 1.35.2.118.0, Minecraft 1.12.2 and the original Forge 14.23.5.2855 launcher.

Installed the release assets +Fugue-0.25.5.jar and scalar-1.12.2-2.11.1.jar into game/mods.

## Quarantined before the first boot

These entries record duplicate bootstrap implementations identified by JAR inspection. Neither entry represents an observed startup crash. The original copies are in game/mods-quarantine.

| JAR | Reason |
| --- | --- |
| MixinBootstrap-1.0.5.jar | Its MANIFEST.MF sets TweakClass to org.spongepowered.asm.launch.MixinTweaker with TweakOrder 0. It bundles its own Sponge Mixin transformer and would register a second bootstrap alongside Cleanroom's bundled Mixin runtime. |
| [___MixinCompat-0.8___].jar | Its MANIFEST.MF also registers org.spongepowered.asm.launch.MixinTweaker. It bundles org/spongepowered/asm/mixin/MixinEnvironment.class. Its mixins.mixincompat.json targets JAVA_8 and contains an empty mixins list. Cleanroom supplies the Mixin implementation this bootstrap previously provided. |

## Source manifest differences

The supplied overrides omit mods/simpleharvest-1.08.jar listed by the launcher manifest and include CustomSkinLoader/LocalSkin/Skins/GreedyCraft.png outside that manifest. The copied instance follows the supplied overrides. Simple Harvest was absent in the source and was never quarantined. The manifest also lists OptiFine HD_U_G5 separately under launcher add-ons.

Boot 01 stopped in PerformantLoadingPlugin.givePriorityInClasspath with NoClassDefFoundError for sun.misc.URLClassPath. Added only com.performant.coremod.PerformantLoadingPlugin to Cleanroom LOADING_PLUGIN_BLACKLIST to skip its legacy classpath manipulation and retain the mod.

## Boot 02 — Shoulder Surfing Reloaded

Moved ShoulderSurfing-1.12.2-1.15.1.jar to game/mods-quarantine after TransformerPositionEyes invoked ASM with the invalid descriptor vg. Installed the author's 1.12.2 build ShoulderSurfing-1.12.2-2.9.6.jar, keeping the camera mod in the pack. Its published SHA-512 matched the downloaded JAR. Source: https://modrinth.com/mod/shoulder-surfing-reloaded/version/1.12.2-2.9.6

## Boot 03 — BetterFps

Changed game/config/betterfps.json algorithm from `rivens-half` to `vanilla`. BetterFps 1.4.8 generated MathHelper.init_BetterFps, which attempted to update static final BF_SIN_TO_COS outside <clinit> and threw IllegalAccessError on Java 25. The JAR and its other options are retained.

## Boot 04 — Sound Physics

Moved Sound-Physics-1.12.2-1.0.10-1.jar to game/mods-quarantine. com.sonicether.soundphysics.CoreModInjector injects SoundPhysics.calculateEntitySoundOffset into Entity.func_184185_a(SoundEvent, float, float). Java 25 reports VerifyError at bytecode offset 26 because the second ALOAD 1 leaves SoundEvent on the operand stack where the invocation requires Entity. soundphysics.cfg has no switch for this base Entity patch. AmbientSounds, Sound Filters and Dynamic Surroundings remain installed.

## Boot 05 — Entity Culling and Forgelin

Added meldexun.entityculling.plugin.EntityCullingPlugin to forge_early.cfg LOADING_PLUGIN_BLACKLIST. EntityCullingTransformer.lambda$static$9 (EntityCullingTransformer.java:330) casts a VarInsnNode to LabelNode when transforming RenderGlobal; the mod config enabled flag is read by injected code after ASM and cannot prevent the cast. Retained the JAR. Removed the default blacklist entry for net.shadowfacts.forgelin.preloader.ForgelinPlugin. Cleanroom skipped both that preloader and the bundled Forgelin mod container, causing MissingModsException for Bountiful, LibrarianLib, More Bees, Scaling Wealth, Tesla Core Lib, Tesla Core Lib Registries, Versioner and Capability Adapter. Scalar supplies Scala and does not replace the Kotlin Forgelin dependency.

Set cleanroom.cache.root.global in the launcher to this instance's cleanroom-cache to keep Kirino's global download and failure-marker writes in the permitted cache scope. Boot 05 hit AccessDeniedException creating the default user-profile .cleanroom directory.

## Boot 06 — Kirino font download

The global cache remap worked. Kirino held startup on a zero-byte Source Han Sans download in this environment. Stopped the stalled test. Enabled Cleanroom's cleanroom.cache.offline mode in the offline-profile launcher so Kirino can use its normal fallback without waiting for outbound network traffic.

## Boot 07 — Phosphor and Fugue Aqua Acrobatics adapter

Set game/config/phosphor.json enable_phosphor=false. Phosphor 0.2.7's mixins.phosphor.json:common.MixinChunk$Vanilla setBlockStateInjectGenerateSkylightMapVanilla(Z)Z found 0/1 injection points on Cleanroom's Chunk. The failed class initialization surfaced in Thaumcraft's ChunkEvents subscriber. LightingEnginePlugin skips its mixins with this config, retaining the JAR and Thaumcraft.

Set game/config/fugue.cfg Enable Aqua Acrobatics Patch=false, retaining Aqua Acrobatics 1.3.5. FugueLateMixinLoader.getMixinConfigs (line 52) throws NoSuchFieldError for AquaAcrobaticsCore.isModCompatLoaded with this pack's version and aborts registration of further late patches.

## Boot 08 — World Selection Advanced

Moved WorldSelectionAdvanced-1.12.2-02.jar to game/mods-quarantine. Its legacy sedridor.worldselectionadvanced.core.Transformer.transform7 rewrites EntityRenderer and fails with NegativeArraySizeException: -1 in ASM Frame.merge during createBytes. FML reported the missing EntityRenderer when constructing Thaumcraft RenderEventHandler. The mod's options concern tooltip presentation and world icons and do not gate startup transformation. Thaumcraft remains installed; world selection falls back to Minecraft's UI.

Rust preflight on this attempt read 534 JARs and 151 scripts with zero corrupt JARs and zero blockers.

## Boot 09 — LibrarianLib's Gson internal type reference

Crash report crash-2026-12-01_23.20.25-client.txt records Hooked preInit failing in LibrarianLib FieldType.resolve (FieldType.kt:30) with NoClassDefFoundError com/google/gson/internal/$Gson$Types. Cleanroom's Gson 2.14.0 exposes the same resolve(Type, Class, Type) operation on GsonTypes. Added a scoped compatibility JAR to classpath.txt with a single forwarding method under the old class name. Gson stays on 2.14.0 and Hooked and LibrarianLib are retained.

The static scan also found FieldTypeKt's reflective lookup of private getGenericSupertype(Type, Class, Class). Rebuilt the local bridge to forward that lookup as well. Boot 10 was stopped during early initialization to apply the completed bridge before the first full retest.

## Boot 11 — block ID range

The Gson bridge passed Hooked preInit. Crash report crash-2026-12-01_23.29.41-client.txt shows ForgeRegistry.add (line 295) rejecting block ID 4096 during AutoRegLib ProxyRegistry.onRegistryEvent. Cleanroom's default forge_early.cfg blacklist suppresses the ID extension transformer in the pack's JustEnoughIDs. Removed only org.dimdev.jeid.JEIDLoadingPlugin from the blacklist for this attempt. Cleanroom recommends Roughly Enough IDs, but the download attempts from the published Modrinth release were blocked by local command policy or Windows TLS credential initialization. The supplied JEID remains available for testing.

## Boot 12–13 — ScalingGUIs init error screen

Boot 12 crash reports `crash-2026-12-01_23.38.32-client.txt` and `crash-2026-12-01_23.38.33-client.txt` both report `LoaderExceptionModCrash: Caught exception from ScalingGUIs (scalingguis)`. During PostInit, `ScalingGUIs.postInit:46` calls `ConfigHandler.initConfigs:64`, `CustomScales.checkCustomEntries:23`, and `JsonHelper.getKeyList:86`. The latter iterates an `ArrayList` and uses `List.remove(Object)` when `Class.forName` cannot resolve a configured GUI. The old `net.optifine.gui.GuiChatOF` entry is absent from the Cleanroom runtime. Removing it during the loop causes `ConcurrentModificationException` at the next iterator step. Minecraft caught the mod loading failure and opened `displayInitErrorScreen`.

Removed only `customIndividualGuiScales["net.optifine.gui.GuiChatOF"]` (scale 9, name `Chat (Optifine)`) from `game/config/ScalingGUIs/ScalingGUIsCustomScales.json`. The JSON backup is at `diagnostics/ScalingGUIsCustomScales.boot-12.json`. ScalingGUIs and the other seven overrides are retained. Fugue 0.25.5 has no ScalingGUIs patch.

The Boot 12 `BiggerChatHistory.onClientSetupFinished:57` stack is from initialization of the already-open error GUI. Its line 54 passes the still-null `Minecraft.ingameGUI` receiver to Cleanroom's reflective setter for `GuiIngame.persistantChatGUI`. ImagineBreaker explicitly throws `NullPointerException` at `AbstractImagineBreaker.fieldBase:316` for a null instance receiver. BiggerChatHistory catches the exception and prints it, then can retry on a subsequent GUI initialization. The JAR and config are retained.

## Final migration inventory

All five quarantined JARs are in `game/mods-quarantine`. Boot 13 uses the same five.

| Quarantined JAR | Reason |
| --- | --- |
| `[___MixinCompat-0.8___].jar` | Duplicate Mixin bootstrap |
| `MixinBootstrap-1.0.5.jar` | Duplicate Mixin bootstrap |
| `ShoulderSurfing-1.12.2-1.15.1.jar` | Invalid ASM descriptor. Replaced by `ShoulderSurfing-1.12.2-2.9.6.jar`. |
| `Sound-Physics-1.12.2-1.0.10-1.jar` | Entity bytecode verification failure |
| `WorldSelectionAdvanced-1.12.2-02.jar` | EntityRenderer ASM frame merge failure |

| Configuration file or launch argument | Final compatibility setting |
| --- | --- |
| `game/config/forge_early.cfg` | Added `com.performant.coremod.PerformantLoadingPlugin` and `meldexun.entityculling.plugin.EntityCullingPlugin` to `LOADING_PLUGIN_BLACKLIST`. Removed `net.shadowfacts.forgelin.preloader.ForgelinPlugin` and `org.dimdev.jeid.JEIDLoadingPlugin` from that list. |
| `game/config/betterfps.json` | `algorithm` changed from `rivens-half` to `vanilla`. |
| `game/config/phosphor.json` | `enable_phosphor=false`. |
| `game/config/fugue.cfg` | `Enable Aqua Acrobatics Patch=false`. |
| `game/config/ScalingGUIs/ScalingGUIsCustomScales.json` | Removed the OptiFine chat override only. |
| `classpath.txt` | Added `libraries/greedycraft/gson-legacy-types/gson-legacy-types.jar` for LibrarianLib. |
| Existing launcher JVM args | `cleanroom.cache.root.global` points to this instance's `cleanroom-cache`, and `cleanroom.cache.offline=true`. |

## Boot 13 — Launcher verification

Ran the existing `scripts/launch-greedycraft-112.ps1 -NoPreflight -LogOut <instance>/boot-13.log` on Microsoft Java 25.0.5.1. Test JVM PID 31352 started at `23:42:35.166 HKT`. `latest.log` recorded OpenAL `Sound engine started` at `23:45:30` and the main `8192x4096 textures-atlas` at `23:46:29`. ScalingGUIs completed its previously failing PostInit stage and Minecraft reached its Post startup check.

The first Custom Main Menu post-init event was recorded at `23:49:32 HKT` in `game/logs/debug.log:73670`. The debug message is emitted by `CMMEventHandler.initGuiPost` for `GuiFakeMain` while it imports vanilla settings into the actual custom main menu. **417 seconds** is the elapsed startup time to that event at one-second log precision. A JVM class histogram confirmed live `GuiCustom` and `GuiMainMenu` objects, and the client thread was in the standard Minecraft render loop. The desktop capture did not expose the game window, and `debug.log` recorded SDL's nonfatal fullscreen mode-change failure.

The load count is **545 mods loaded, 544 mods active**. Boot 13 FML identified 545 mod containers and logged Scalar as the sole configuration-disabled container, matching the previous FML count. The pre-discovery server-side BedPatch filter runs before that total. The literal Forge success message `Forge Mod Loader has successfully loaded … mods` was absent from the verification logs, so the result uses the discovery count, disabled-container count, and subsequent main-menu evidence. The run added zero crash reports and neither `latest.log` nor `debug.log` contains `displayInitErrorScreen` or the BiggerChatHistory stack from Boot 12.

The temporary ScalingGUIs `B:logNames=true` diagnostic was restored to `false`. Its expected label did not appear in the logs. A temporary Java attach probe failed to initialize and accounts for the instrumentation errors in the test stderr. The menu evidence came from the existing Custom Main Menu debug log and JDK inspection. At `23:56:33 HKT`, the verified JVM received a console shutdown signal on its dedicated console. Minecraft logged `Stopping!`, audio cleanup and completion of shutdown hooks. PID 31352 exited.


## Boots 14–17 — Java 25, OptiFine and main-menu verification (2026-12-02 HKT)

Boot 17 reached the custom menu and stayed there through a normal window close. PID 24584 started at 00:55:33.310. The first Custom Main Menu unsupported-button message appeared at 01:00:35 in game/logs/debug.log, about 302 seconds after launch (log resolution 1 second). A live class histogram showed one GuiCustom and one GuiMainMenu. At 01:01:52 Minecraft logged Stopping!, audio shutdown and completed shutdown hooks. Exit code 0. There were eight crash reports before and after Boot 17, and zero java.exe processes after shutdown.

| Comparable Cleanroom phase totals | Time |
| --- | ---: |
| Pre-change timings file | 417.833 s |
| Boot 17 timings file, written 01:00:32 | 276.841 s |
| Reduction across the 17 phases | 140.992 s (33.74%) |

These sums come from version 4 of game/config/cleanroom_load_timings.dat. The timer covers loading phases. The previous Boot 13 log measured about 417 seconds from JVM creation to its menu marker. Boot 17 reused StellarCore's populated model cache.

| Boot 17 main-menu sample (HKT) | ZHeap used / committed / max (MiB) | Windows working set (bytes) | Windows private bytes |
| --- | ---: | ---: | ---: |
| 01:00:50 | 5458 / 7322 / 8192 | 10254909440 | 5076230144 |
| 01:01:42 | 5184 / 6586 / 8192 | 9837420544 | 5271814144 |

Measured with Microsoft Java 25 jcmd GC.heap_info and Get-Process. No comparable historical menu memory sample exists. The launcher now requests 2G initial heap, 8G maximum and a 5G soft target when the maximum permits it. ParseFile and the threshold checks passed. The running JVM confirmed ZGC, 30-second uncommit, compact object headers, string deduplication and disabled explicit GC.

- The prescribed preflight before Boot 14 took 7,213 ms and read 640,406,446 bytes across 537 JARs and 151 scripts. It reported 0 corrupt JARs, 0 blockers, 7 cautions and 2 duplicate slugs.
- All 34 CP936 originals were backed up under diagnostics/gbk-backup. All 30 converted JSON files parsed and all 34 converted files were UTF-8 without BOM. Strict decoding passed for 1,908 files immediately after conversion and 1,909 after Boot 17 shutdown. The reward set included zh_ch_sponsor_chest.json and 26 zh_cn files. The requested camera defaults, sponsor guards, MemoryCleaner thresholds, BetterFps and JEI settings were applied. The acceptance run stopped at the menu. World login, first-person rendering, shader rendering inside a world and join latency were outside the measured run.
- Boot 14 produced crash-2026-12-02_00.40.43-client.txt. The verifier found SmoothFont's FontRendererHook where a String receiver was required in the OptiRefine-wrapped character-width method. Disabled SmoothFont by renaming its JAR to .jar.disabled. Restored the splash setting changed by Forge's crash recovery. Disabled StellarCore's ASMModParserImprovements because CleanMix reported the target class already loaded.
- Boot 15 produced crash-2026-12-02_00.45.43-client.txt. Serene Seasons injected the rain-particle arguments in reverse order under OptiRefine. Locally patched Fugue 0.25.5's EntityRendererTransformerTransformer to apply its existing correction when OptiRefineBootstrap is present. Live JAR SHA-256 bf1efc160a00261c55fdaeba5d8d67081cd9179115c3932eb68cab20710cd308.
- Boot 16 produced crash-2026-12-02_00.54.07-client.txt two seconds after its menu event. Better Foliage loaded RenderChunk local slot 22 (BufferBuilder) where its hook required slot 20 (BlockRenderLayer). Adjusted its two RenderChunk transformer branches for OptiRefine. Live JAR SHA-256 eb4f872d8750b3ae341e898f4817c8e254678b0750fc890e635038a914bbf261. Original Fugue and Better Foliage JARs are in diagnostics/compat-backup. Upstream replacements would overwrite these local changes.
- On Boot 17 Forge detected OptiFine_1.12.2_HD_U_G5. OptiRefine 0.3.0-alpha loaded. net.optifine.shaders.SMCLog reported NVIDIA OpenGL 4.6 and loaded ComplementaryShaders_v4.0.2.zip at 00:55:43. The pack warned about unmapped optional block/entity IDs. StellarCore 1.6.11 loaded 7,524 block models and 14,459 item models and completed vertex/UV deduplication. All four requested JARs remained installed.
- [File-by-file inventory](diagnostics/boot-14-17-files.tsv) lists the launcher, repairs, backups, and observed instance files created, rewritten or rotated across the verification runs. Runtime changes were identified from path, byte length and last-write time.

## Boots 18–19 — Lag/stutter elimination and Alfheim 1.6 verification (2026-12-02 HKT)

- Fixed ZGC continuous GC thrashing by raising launcher defaults from -Xms2G -Xmx8G -XX:SoftMaxHeapSize=5G (which sat below the 5,184–5,458 MiB main-menu live heap) to -Xms4G -Xmx10G -XX:SoftMaxHeapSize=8192M (dynamic rule: MaxMem - 2G for >=9G, MaxMem - 1G for 8G, never below 7G).
- Eliminated dual backup disk stalls by setting romabackup.cfg onStartup=false, delay=60 and ackups.cfg ackupInterval=0.
- Installed SHA-512 verified Alfheim-1.6.jar and !Red-Core-MC-1.8-1.12-0.7.1.jar to replace disabled Phosphor 0.2.7 (moved to mods-quarantine).
- Smoothed frame pacing: optionsof.txt (ofSmoothWorld:true, ofChunkUpdatesDynamic:false), options.txt (maxFps:120), and StellarCore runtime switches (AlwaysDeferChunkUpdates=true, NoGLError=true, ChunkTileEntityCache=true, ChunkTileEntityMapImprovements=true, StitcherCache=true).
- Boot 19 reached custom main menu with **0 new crash reports**, confirming Alfheim 1.6, Red Core 0.7.1, OptiFine_1.12.2_HD_U_G5, OptiRefine 0.3.0-alpha, ComplementaryShaders_v4.0.2.zip, and StellarCore 1.6.11 all loaded cleanly.
- Profiling Boot 19 showed enabling StellarCore BakedQuadVertexDataCanonicalization/SimpleBakedModelCanonicalization/ModelBlockStringCanonicalization/ParallelTextureLoad alongside FoamFix + OptiFine doubled quad hashing and added +45s to RELOAD_ITEMS (351.5s vs Boot 17's 276.8s); those 4 switches were reverted back to alse while keeping all verified anti-stutter runtime flags active.

## Boot 20 — World-join crash, main-menu GBK garbling, and startup freeze fixes (2026-12-02 HKT)

- **BetterFoliage + OptiRefine world-join crash (`Hooks.renderWorldBlock` `blockAccess=null`)**: OptiRefine skips `rebuildWorldView` so `this.worldView` stays `null`, replacing `renderBlock` calls with a local `ChunkCacheOF`. Boot 16's premature replacement of `renderBlock` broke OptiRefine's match point. Rebuilt `BetterFoliage-MC1.12-2.3.2.jar` (SHA-256 `0cbb4729eb3d7547fa6b5db06dd39433d36e903bec60095967bcd8161c7805f3`) to preserve OptiRefine's `renderBlock` match point and route through the overlay wrapper with live `ChunkCacheOF` and `MinecraftForgeClient.getRenderLayer()`. Verified offline with Java 25 `-Xverify:all` against the full transformed `RenderChunk`.
- **Main-menu GBK garbled announcements**: Replaced `web:http://json.tcreopargh.xyz/greedycraft-announcements.txt` (served as raw CP936/GBK without charset) in `config/CustomMainMenu/mainmenu.json` with inline UTF-8 Unicode-escaped text. Audited all 1,847 config/resource/script text files (0 UTF-8 decode failures).
- **Startup freeze & network stalls**:
  - Identified via live `jcmd Thread.print` during the 74.3s `(Not Responding)` stall that `BetterFpsResourcePack.resourceExists` lacked a `"betterfps"` domain guard, triggering `URLClassPath.findResource` across all 545 mod JARs on every StellarCore missing-resource probe (~39,830 TConstruct + BetterFoliage + SoundHandler probes). Added domain guard to `BetterFps-1.4.8.jar` (SHA-256 `6e7c251745c5104920bfc4629323e17e631d9929ef28c6c2aaeab99357076dee`).
  - Quarantined obsolete `letsencryptcraft-1.10.2-1.2.0.jar` (~5s main-thread HTTPS stall removed), patched `MCA-1.12.2-6.1.0-universal.jar` `preInit` to skip blocking `minecraftcomesalive.com/api/supporters` GET (~14–21s stall removed), configured `ProjectIntelligence/options.json` to use local `ModDocs`, disabled `customloadingscreen.cfg` `smooth_init`, and restored Boot 18 `optionsof.txt`/`options.txt` settings.
- **Measured live startup result**: Surge load time dropped from **299.5 s -> 204.7 s (-94.8 s, -31.6%)**, TextureStitch gap dropped from **44 s -> 15 s**, longest Windows `(Not Responding)` span dropped from **74.3 s -> 32.7 s**, SoundHandler 14 s gap & all startup network timeouts eliminated, **0 new crash reports**.

## Boot 21

On 2026-12-02 HKT the extracted Windows v1.2 package ran on Microsoft OpenJDK 25.0.5.1 with the standard graphics settings and `ComplementaryShaders_v4.0.2.zip`. CIM access was denied in the test session, so the launcher used its documented 16 GiB fallback. An independent Windows physical-memory query reported 31.82 GiB. The default launch selected `balanced`, G1GC, `-Xms2G` and `-Xmx7G`. At the menu, `jcmd VM.flags` confirmed G1GC, compressed object pointers, compact object headers, string deduplication, 16 MiB regions and a 60,000 ms periodic GC interval.

| Menu sample or startup metric | Boot 17 · ZGC | Boot 20 · ZGC | Boot 21 · G1GC |
| --- | ---: | ---: | ---: |
| Heap used (MiB) | 5,458 | — | 5,078.43 |
| Heap committed (MiB) | 7,322 | — | 7,168 |
| Windows working set (GB, decimal) | 10.255 | — | 10.000 |
| Windows private bytes (GB, decimal) | 5.076 | — | 12.073 |
| Sum of 17 Cleanroom phases (s) | 276.841 | — | 226.263 |
| Surge load time (s) | 285.855 | 204.749 | 236.960 |
| JVM creation to first Custom Main Menu event (s, approximate) | 302 | — | 254 |
| New crash reports | 0 | 0 | 0 |

PID 32816 started at 15:17:03.554. At 15:21:18, `debug.log` recorded the first `[custommainmenu]: Found unsupported button` event from `CMMEventHandler.initGuiPost`. At 15:21:33.861, Windows reported a working set of **9,999,720,448 bytes** and **12,073,000,960 private bytes**. `jcmd GC.heap_info` reported **5,200,313 KiB used** and **7,340,032 KiB committed**. Both requested jcmd commands exited 0. The version 4 timing file was rewritten at 15:21:16. Boot 20's Surge value comes from its archived 14:31:31 log entry. Dashes indicate historical measurements unavailable for that run.

Against the Boot 17 sample taken 15 seconds after its menu event, Boot 21 saved 379.57 MiB of used heap and 154 MiB of committed heap. The Windows working set fell by 2.49%, while private bytes rose by 6.997 GB. The whole 7 GiB G1 heap was committed at sampling time. The Cleanroom phase sum fell by 50.578 s versus Boot 17. Surge took 32.211 s longer than Boot 20. These values describe one standard-graphics menu run. In-world chunk throughput and low-preset memory use still require measurements during play.

### Launcher and preflight checks

The portable launcher produced the following dry-run selections. All five commands exited 0. The graphics files and backup directory state were identical before and after them.

| Requested arguments | Effective profile | GC | Initial / maximum heap | Explicit ZGC soft max |
| --- | --- | --- | --- | --- |
| `-Profile auto` | balanced | G1 | 2G / 7G | — |
| `-Profile low` | low | G1 | 2G / 6G | — |
| `-Profile balanced` | balanced | G1 | 2G / 7G | — |
| `-Profile high` | high | ZGC | 4G / 10G | 8192M |
| `-GC zgc` | balanced | ZGC | 2G / 7G | — |

The emitted G1 and high-profile ZGC flags each passed `java.exe … -version` with exit code 0. The standalone Rust preflight read 639,386,617 bytes across 536 JARs and 151 scripts in 1,350 ms. It exited 0 with 0 corrupt JARs, 0 blockers, 6 cautions and 2 duplicate slugs (`chunkgenlimiter` and `endercore`). The live launch then used `-NoPreflight -LogOut`.

### Chunk settings and MAGE

The three game trees now use a chunk generation limit of 6 and a 20 ms tick budget. The standard client uses six chunks of view distance, unlimited FPS (`maxFps:260`) and two mipmap levels. Dynamic chunk updates are enabled. OptiFine lazy chunk loading, Smooth World and StellarCore's forced chunk-update deferral are disabled. The separate low-end launcher applies the five-chunk, unlimited FPS (`maxFps:260`), shader-off preset and backs up the four graphics files on first use.

The cache, portable package and repository mirror all contain `mods/MAGE-0.2.4.jar` with SHA-256 **`410935eeb22c48471606fa69a799737085e04673531b7ad4e8d575a1ac73c554`**. The original is saved at `.cache/greedycraft-1.12.2-cleanroom/diagnostics/compat-backup/MAGE-0.2.4.jar` in the build workspace, SHA-256 `09329e3b948f3f36a886550a9525fd2c0b5338b0be14a3c6c3425b3e135d54ba`. Java 25 compiled the hook with `--release 8` (class version 52). Bytecode comparison confirmed the original Minecraft tick interpolation and Forge event dispatch on every call. A repeated nonstandard size skips only the warning. The two signature files and manifest entry digests were removed. All 81 other archive entries and the main manifest attributes matched the original. The earlier world session logged 2,812 warnings for size 768. Boot 21 recorded zero lightmap-size warnings over its menu run.

The initial `CloseMainWindow()` request left the SDL game window open. A normal `WM_CLOSE` addressed to the GreedyCraft SDL window at 15:23:33 produced Minecraft's `Stopping!` message and completed shutdown hooks at 15:23:34. The client exited 0. The crash-report directory contained the same single pre-existing report before and after the run. The final process check found zero `java.exe` or `javaw.exe` processes. Raw jcmd, Windows and shutdown samples are in `.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-21-metrics.txt` in the build workspace.

## Boot 22

The patched OptiRefine 0.3.0-alpha JAR includes the `CtmSpriteBridge` connected-texture fix (SHA-256 `4053ca60b9063b1409dd0ab5f0d13e2f7d1f969fa22366b24e4e9ada052c05d2`). Chisel entries containing `-ctm` rose from 84 to 419, including `cautiontape-ctm`. Surge reported 186.443 s, with zero new crash reports and zero MAGE lightmap warnings.

With NMT enabled and a 2G / 6G low-profile heap, menu working set was 7.55 GB, private working set 7.48 GB and private bytes 7.86 GB. Java reported 4,960 MB of committed heap and 3,954 MB used. The JVM configured 12 compiler threads and 15 G1 refinement threads. Four Default Improved PBR packs and both material maps were still active at sampling time.

Following that measurement, the G1 launcher caps compiler, parallel GC, concurrent GC and refinement threads at 4/6/2/4 for low and 6/8/2/6 for other G1 profiles, scaled down on smaller CPUs. G1 uses 8 MiB regions through a 6 GiB maximum heap and 16 MiB above it. Code cache reservations are 160 MiB (low) and 192 MiB (other G1). Both profiles tighten heap and metaspace free ratios and request periodic GC at 30 s and 45 s respectively. The low-end graphics preset disables normal and specular maps alongside shaders and removes the four Default Improved PBR packs from the active list.

## Boot 23

Boot 23 ran `-Profile low` (`-Xms2G -Xmx6G`, G1GC, no NMT) with the tuned launcher and updated low-end preset (shaders, normal/specular maps, Better Foliage and the 4 `Default Improved PBR 1.12*.zip` packs disabled; FPS unlocked at `maxFps:260` with VSync off).

- Startup: Custom Main Menu reached in **196.8 s**; Surge reported **184.775 s** (vs 236.96 s in Boot 21 and 276.84 s in Boot 17).
- Memory (35 s post-menu steady state): Windows Working Set **7.48 GB** (6.96 GiB, -25.2% vs Boot 21), Task Manager Private Working Set **7.41 GB** (6.90 GiB), Private Bytes **7.75 GB** (7.22 GiB, -35.8% vs Boot 21), Java heap **5,008 MiB** committed / **4,617 MiB** used with `G1HeapRegionSize=8M`, `CICompilerCount=4`, `ParallelGCThreads=6`, `ConcGCThreads=2`, `G1ConcRefinementThreads=4`, `ReservedCodeCacheSize=160M`.
- CTM / Stability: Atlas `8192x8192` stitched **419** Chisel `-ctm` entries (`cautiontape-ctm=True`), **0** new crash reports, **0** MAGE lightmap warnings, graceful `WM_CLOSE` exit `0`, **0** remaining Java processes. Raw metrics are in `.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-23-metrics.txt` in the build workspace.

## Boot 24 – Boot 27 (Sign Crash Fix, Off-Heap Pool Cap, Furniture Mirror Fix & HPROF <= 6 GiB Breakthrough)

Following an in-world test that exposed `TileEntitySignRenderer` `ArrayIndexOutOfBoundsException: Index -1 out of bounds for length 10` (`crash-2026-12-02_17.06.11-client.txt`) and a `12.95 GiB WS / 16.10 GiB Private` off-heap spike (`42` `ChunkRenderWorker`, `402` `BufferBuilder[]`, `1,622` `BufferBuilder`, `2,358,759` CQR `BlockInfo`), the following verified fixes were deployed across all three instances (patch sources archived under `patches/`):

1. **`optirefine-0.3.0-alpha.jar`** (SHA-256 `a1672d318fa426c4605ae04470ee330a46c758d24a6997e023dd0ca54fa72079`):
   - Added `@Slice` (`0.046666667f`..`90`, `require=1, allow=1`) to `MixinTileEntitySignRenderer.optiRefine$cullDistantSignText` so it never intercepts `DESTROY_STAGES` (line 54) or the texture-matrix pop (line 95); audited all 9 `@Expression` sites across all 328 classes.
   - Added `@ModifyArg` in `MixinChunkRenderDispatcher` capping automatic `budget` at `10` (cutting default per-renderer direct buffer pools on 20-thread CPUs from `2,010 MiB` down to `110 MiB`).
   - Preserved `CtmSpriteBridge` (419/419 Chisel `-ctm` sprites).
2. **`furniture-6.3.1-1.12.2.jar`** (SHA-256 `91fac0f541bc8adf5553b30f0ee05edf707a60bb71dd28851cbafbd09972adc3`):
   - Deferred `MirrorRenderer.mirrorGlobalRenderer` world binding until an eligible mirror renders, and added client-thread `WorldEvent.Unload` detachment + GL texture disposal (`MirrorWorldLifecycle`), eliminating the unconditional duplicate `RenderGlobal`/`ChunkRenderDispatcher` (`-3,910 MiB` combined initial direct-buffer pool vs original two-dispatcher baseline).
3. **HPROF Dominator Fixes (`foundation-0.22.2.jar` + `StellarCore-1.6.11.jar`)**:
   - Boot 26 live 5.04 GB HPROF dominator analysis (`68.89M` objects, `208.3M` edges) identified `552.9 MB` (`527.3 MiB`) permanently pinned in `ActualClassLoader`'s strong `.class` `byte[]` cache plus `30.3 MB` in `CustomLoadingScreen` (`ClsManager`).
   - Added `FoundationFileCache` / `FileClassBytes` weak-value transition after mod init (offline unit-tested for GC eviction, JAR re-read, generated classes, and concurrency) and `PatchSplashLifecycle` cleanup.
4. **Config & Launcher Polish**:
   - Disabled CQR eager structure preloading (`cqrepoured.cfg` `cacheStructureFiles=false`, removing `2,358,759` `BlockInfo` objects), disabled global `fpsreducer` unfocused 5 FPS cap, lowered `concheckrmd.cfg` hard RAM check from `6144` to `4096` MB, defaulted `optionsshaders.txt` to `shaderPack=OFF` with normal/specular maps off (`ComplementaryShaders_v4.0.2.zip` remains selectable), and tuned 6-chunk G1GC (`-Xms1536M -Xmx5G`, `-XX:MaxDirectMemorySize=1024M`, `-XX:+ExplicitGCInvokesConcurrent`, `-XX:MinHeapFreeRatio=5`, `-XX:MaxHeapFreeRatio=15`, `-XX:G1PeriodicGCInterval=20000`, `maxFps:260`, `enableVsync:false`).

### Boot 27 Verified Steady-State Results (6-Chunk Standard Launcher, No NMT)
- **Windows Working Set**: **`5.704 GiB`** (`6,124,789,760` bytes)
- **Task Manager Private Working Set**: **`5.645 GiB`** (`6,060,744,704` bytes = `5,780 MiB`)
- **Windows Private Bytes**: **`5.964 GiB`** (`6,403,530,752` bytes)
- **Java Heap**: **`3,264 MiB` (`3.19 GiB`) used / `3,744 MiB` (`3.66 GiB`) committed** (`G1HeapRegionSize=8M`)
- **CTM & Stability**: `419` Chisel `-ctm` sprites (`cautiontape-ctm=True`), **0** new crash reports, **0** MAGE lightmap warnings, Surge load `241.7 s`, graceful exit `0`, **0** remaining Java processes. Raw metrics: `.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-27-metrics.txt`.

## Boot 28 — 冰面渲染、Windows 启动防未响应与切光影提速补丁（2026-12-02）

- **冰面渲染修复（0 额外内存）**：
  - `patches/PatchDeferredNS.java` -> `optirefine-0.3.0-alpha.jar`（`MixinShaders.optiRefine$restoreDeferredNS`）：在 `net.optifine.shaders.Shaders.renderDeferred()` 尾部，当 `configNormalMap=false` 或 `configSpecularMap=false` 时重置 `GL_TEXTURE2` / `GL_TEXTURE3` 为 `Shaders.defaultTexture` 的 1×1 平法线/零高光贴图，彻底修复 OptiFine G5 延迟渲染后 `colortex2` 屏幕缓冲残留在法线槽导致 `gbuffers_water` 中冰面每格重复错误法线/条纹的问题。
  - `shaderpacks/ComplementaryShaders_v4.0.2.zip.txt` 新增 `NORMAL_MAPPING=false`；`optionsshaders.txt` 将 `shadowResMul` 恢复 `1.0`（匹配 `shadowMapResolution=1024`）。
- **Windows / SDL3 启动与加载防“未响应”**：
  - `patches/PatchWindowPump.java` -> `cleanroom-0.7.16-alpha-universal.jar` + `TConstruct-1.12.2-2.13.0.183.jar`：将 `CleanroomWindowBridge.pump()` 的 `SDL_IsMainThread()` 校验扩展至全平台（避免后台 `CustomLoadingScreen` 线程在 Windows 违规跨线程 `SDL_PollEvent`）；修复 `FMLClientHandler.processWindowMessages()` 原本仅放行 Linux (`platform == 1`) 导致 Windows 主线程全程不泵消息的 Bug，改为 50ms 节流主线程直泵；并在匠魂熔炼配方循环、`JEI IngredientFilter`、`TextureMap` 精灵加载与 `ShaderPackParser` 中注入轻量事件泵检查点。
- **切光影卡顿大幅优化**：
  - `patches/PatchJeiSelectiveReload.java` -> `jei_1.12.2-4.16.1.302.jar`：当选择性重载不包含 `VanillaResourceType.LANGUAGES`（如仅切换光影）时跳过 JEI 全量 24 秒重建。
  - `patches/PatchFoamFixDedup.java` -> `foamfix-0.10.14-1.12.2.jar`：修复 Java 25 下 `Deduplicator` 对 `final` 字段与 `Reference` 字段反射写入失败导致的 9,804 行堆栈刷屏与耗时。
  - `patches/PatchShaderPackParser.java` -> `OptiFine_1.12.2_HD_U_G5.jar`：对 `ShaderPackParser.collectShaderOptions` 做单次 `#ifdef` 宏名索引，消除 O(N×M) 重复正则扫描。
- **Boot 28 实机验收（6 区块标准启动，`shaderPack=OFF`）**：
  - Windows Private Working Set：**`5.880 GiB`**（`6,314,033,152` bytes）；Working Set：**`5.938 GiB`**；Java Heap：`3,221 MiB used / 3,760 MiB committed`；
  - `foamfix_dedup_errors=0`，`mixin_or_verify_errors=0`，`crash_reports` 新增 `0`，Chisel CTM `419/419`（`cautiontape-ctm=True`），`graceful_window_exit=0`，Rust 预检 `536 JAR / 151 scripts / 0 corrupt / 0 blockers`。

## Boot 29 — 自适应内存、暮色森林木门、搜索索引和便携包（2026-12-03 HKT）

- 标准 G1 档取物理 GiB 的一半并四舍五入，最大堆在 5–10 GiB 之间。初始堆为 1536M。低端入口及自动探测失败时的标准档使用 5G。显式 `-MinMem` / `-MaxMem` 优先。DryRun 在 8 / 12 / 15.8 / 24 GiB 输入上分别给出 5 / 6 / 8 / 10G，实机还检查了 low、high 与手动 12G。
- 暮色森林的八种木门使用普通 `ItemDoor`，原包提供方块状态和上下半门贴图，缺少物品模型及对应绑定。客户端在 Forge 的 `ModelRegistryEvent` 将八件物品绑定至各自的 inventory 模型，ResourceLoader 提供模型，复用原门材质。原模组的转化木门沿用暮色橡木纹理。Chisel 的五处 CTM 元数据改为引用包内实际存在的贴图路径。
- 启动末段、集成服建图及退图均会重建搜索索引。FoamFix 现在仅在 JEI 自己的物品搜索适配器已安装、过滤器就绪且功能启用时，跳过原版创造栏的重复物品枚举。配方和其他索引照常刷新。Boot 29 在上述三个阶段各命中一次。
- 修正 7–10 级附魔锁引用的四个无效技能键，使用本包已有的 `reskillable:attack`，维持等级 50。Mystical Agriculture 此配置中已关闭精华炉与终极种子加工机，但 JEI 错用终极炉开关来决定是否注册后者。将依赖精华炉的终极炉开关与已禁用的父项对齐，避免因注册空气物品而中断后续 JEI 配方。
- 新分发包默认离线名为 `Steve`，保留本机环境变量及显式玩家名。移除模板中的个人 EULA 确认名，Git 排除登录信息、UUID/皮肤缓存、地图和世界备份。本地打包器使用当前提交和指定 Java 运行时构建单一 7z，并生成 SHA-256 校验文件。沿用旧离线名可继续使用既有角色身份。

### 实机验收

同一台 31.8 GiB 主机，6 区块标准画质、16 个材质包、光影关闭、无 NMT。实测 G1 使用 `-Xms1536M -Xmx10G` 及 1 GiB 直接内存上限。主菜单后 16 秒采样，任务管理器专用工作集 **5.769 GiB**（6,194,839,552 字节），总工作集 **5.837 GiB**，堆已用 **3,397 MiB**，已提交 **3,728 MiB**。

| 指标 | Boot 28 | Boot 29 |
| --- | ---: | ---: |
| JVM 创建到首个主菜单事件 | 256.135 秒 | 286.524 秒 |
| Surge 计时 | 243.839 秒 | 251.519 秒 |
| Surge 完成至主菜单（日志精度 1 秒） | 约 9 秒 | 约 5 秒 |
| 新建 BoP 世界至客户端可操作 | 未采集 | 43.028 秒 |

本轮使用临时客户端验收模组及 `-NoPreflight`，直接从默认新建世界所用的集成服入口创建固定种子、开启结构的独立 BoP 创造世界。早期 JAR 枚举在两次记录中耗时差异约 19 秒，后续模组发现耗时约 1.3 / 7.9 秒。整段启动本次增加 30.389 秒，历史样本不足以量化新建世界整体加速幅度。发行启动器默认执行 Rust 预热。

- 在新世界服务器端实际放置八种木门，客户端接收后检查八个物品模型和十六个上下半门模型。全部 24 个模型有可渲染面，并命中预期暮色门贴图。创造栏按当前语言搜索钻石命中原版钻石，JEI 搜索该模组命中 343 件物品。
- Chisel 图集逐项比对保留 Boot 28 的全部 419 项，另新增 `chisel:blocks/blood_magic/bloodrunearranged-ctm`，合计 420 项。FoamFix 去重错误、Mixin/字节码验证错误、无效技能键和上述 JEI 插件失败均为 0。新增崩溃 0，游戏正常退出码 0。清除临时探针后的发行模组集通过 Rust 预检，537 个 JAR、151 个脚本、0 坏包、0 阻断。
- 原始采样位于测试树 `diagnostics/boot-29-metrics.txt`。测试世界保存在同树 `diagnostics/`，便携包仅包含发行模板。

### 补丁来源

FoamFix 原始输入为测试树 `diagnostics/compat-backup/foamfix-0.10.14-1.12.2.jar`，SHA-256 为 `376aab403b393ec1b107d339ee48b758851d2f70c90c31d3de0753e7a7f89263`。用既有 `JeiFoamPatchIO`、ASM 9.10.1 分别对同一原件运行 `PatchFoamFixDedup` 和 `PatchCreativeSearch`，将产出的两个类及按 `--release 8` 编译的 `CreativeSearchReuse` 合入新 JAR，移除原签名与失效的条目摘要。Boot 28 的 Deduplicator 类逐字节匹配。木门注册器使用现有 SRG 参考 JAR 编译为 class 52，运行 JAR 仅含入口及事件订阅器。

### 其他资源路径复核

Boot 29 仍记录 28 条其他贴图加载告警。对其中七个能定位原图的错误路径作了定向修正。Thaumcraft 四个 MTL 含有开发机路径、反斜线或重复 PNG 扩展名，共涉及五张原图。Dungeons2 苔石饰面底面的资源名拼写错误，Ambience 的四个铃模型使用了新版深色橡木资源名。本包的 Forge MTL 解析器及原版 JSON 模型解析器离线验证了这九个覆盖文件。五份 Chisel 元数据及本轮模型均通过普通 ResourceLoader 层提供，用户材质包可覆盖。标准配置的 16 个材质包均未覆盖这些文件。其余 21 条涉及粒子、可选纹理和动态资源，实际画面影响尚未全部确认。四个进度错误来自脚本主动移除的原版配方，保留整合包定制的合成规则。

### 本次交付文件 SHA-256

| 相对独立仓库的路径 | SHA-256 |
| --- | --- |
| `instance/game/config/ichunutil.cfg` | `eba0ab995943450b4d43974ed361f46768decf3ba2451a03a7a534b1534074e0` |
| `instance/game/config/mysticalagriculture.cfg` | `d40494a9ee984988871e31578e487fba901e0743ac2d451cb8e8fde200840fb1` |
| `instance/game/mods/foamfix-0.10.14-1.12.2.jar` | `5305eb8f075c49e526ad416b8df7ca399162cb74ec9e1671cb80c4403276caf3` |
| `instance/game/mods/gc112-twilight-door-models-1.0.jar` | `5553e032d0230df7966590bba7f015d02b810d64661e85d98379a84f41482d20` |
| `instance/game/resources/ambience/models/custom/bell_between_walls.json` | `01dc8ae2cfebf99f68bb6ee7d3785f945d526a3f2135798d329cb7d14992264d` |
| `instance/game/resources/ambience/models/custom/bell_ceiling.json` | `ac6cee6b55fe458691af0f1eaeb88463d968ebeca87515f5742024ca9287b774` |
| `instance/game/resources/ambience/models/custom/bell_floor.json` | `78b7dab22d890898e7e2541215aa053156702f280874fb50f2712d853828db2e` |
| `instance/game/resources/ambience/models/custom/bell_wall.json` | `cd38257705ca385201124d37927d05aad0b10c62bdd18ce142332bd3d50201a1` |
| `instance/game/resources/chisel/textures/blocks/blood_magic/bloodrunearranged.png.mcmeta` | `5168e60747e76356f39fe4ffb1bdd8ea18b320c076edf44221667302e83f3c21` |
| `instance/game/resources/chisel/textures/blocks/blood_magic/diagonal/runediagonalbricks-0.png.mcmeta` | `083f3be418c9e533bbcee65b8db184ed7eb1dae8cf0ef912d3b31efeb6b2cd18` |
| `instance/game/resources/chisel/textures/blocks/blood_magic/diagonal/runediagonalbricks-1.png.mcmeta` | `f27f762544c59523e481b79cfb4a2c75133a1c1b1f8573aca6e6213745daaa8d` |
| `instance/game/resources/chisel/textures/blocks/blood_magic/diagonal/runediagonalbricks-2.png.mcmeta` | `e0e04b96a4a430020e439f0913481bd3372d6fb5eedfce87bb86f8e989948cd3` |
| `instance/game/resources/chisel/textures/blocks/blood_magic/diagonal/runediagonalbricks-3.png.mcmeta` | `f982985c0d945a7f036bece4d27e8a6656d06c55421025a1e5ee4b2de8152289` |
| `instance/game/resources/dungeons2/models/block/quarter_facade_cobblestone_mossy.json` | `50f952a34a02c8dfd1c83a2dfa317fce6004e1a6d6ec69a35624f5f6d25d62a0` |
| `instance/game/resources/thaumcraft/models/block/arcane_workbench_charger.mtl` | `d9a638396d0caf978540bc57f63aeb8757163db3601e36f130c26997afb8c96b` |
| `instance/game/resources/thaumcraft/models/block/golembuilder.mtl` | `4add045aad044807c1d7b18614353f80a2db46a82e52c38ad95f7544c914fd63` |
| `instance/game/resources/thaumcraft/models/block/thaumatorium.mtl` | `4459bfe2b4462b843f9006f4c0f97767346bbd70dd3b557071428618871095f1` |
| `instance/game/resources/thaumcraft/models/item/scanner.mtl` | `076854e70d2e71d3565543ff9b87002dda27ec7cfc9134706e793a70feea7f91` |
| `instance/game/resources/twilightforest/models/item/canopy_door.json` | `1c417dde88c89c4f2443d0ac13a219b62b3ec2cb761171f146678aafe8a01b54` |
| `instance/game/resources/twilightforest/models/item/dark_door.json` | `2714a9a0a01c799fe2087cc3b06f7aca07661bbb767993126768948df61a7e8b` |
| `instance/game/resources/twilightforest/models/item/mangrove_door.json` | `995c67e0da1ef5115bcc0e1b7ff313bc8be0487b54d27454618116e266885a29` |
| `instance/game/resources/twilightforest/models/item/mine_door.json` | `5e8e1142460404917e5c363030ef25ad791349b573d5dd1f5ca028084b22cc63` |
| `instance/game/resources/twilightforest/models/item/sort_door.json` | `55e5b99da11d379b1d469f613a8ff1cab836ece6a2775203cdcaa9caa443f522` |
| `instance/game/resources/twilightforest/models/item/time_door.json` | `4c41a2f7653b854b2b35aeb1d0fcbd850725dcdb62b6f58a3d1f19db76bb926f` |
| `instance/game/resources/twilightforest/models/item/trans_door.json` | `5a66316cb3aba777bd6381ea0cca67e375cd358478cff119f9e7e27516f0e7fe` |
| `instance/game/resources/twilightforest/models/item/twilight_oak_door.json` | `5a66316cb3aba777bd6381ea0cca67e375cd358478cff119f9e7e27516f0e7fe` |
| `instance/game/resources/twilightforest/models/item/wood_door.json` | `a3588c3557236ac2f312127f93d21bb1e29d713e4b92900291d26bc8440bcc6e` |
| `instance/game/scripts/compat/compatskills/nbt_lock.zs` | `a42c9918ede22787ed741298947e4251e83d6d7fec8afc6bcb36cb49a2f7b099` |
| `patches/foamfix-creative-search/CreativeSearchReuse.java` | `23590d372395959c1a26245f033771583e5391cbb484aacf066495ba0acef9be` |
| `patches/foamfix-creative-search/PatchCreativeSearch.java` | `c1a0f126f4e6e8519d2f68656d4b4c8f6b3822cad0ce794782d6d2821574c67b` |
| `patches/twilight-door-models/TwilightDoorModels.java` | `008d6c5f1a88e82ed8cf05786d714a18ab436930c537d0587f066341e3a91706` |
| `scripts/launch-greedycraft-112.ps1` | `6b830bf33381f4c8d89aa373e9429fc7161013c39213137c797b2f3d59667fec` |
| `scripts/package-greedycraft-112.py` | `774466b9b4cfa4c54a7723a7f784451db2018fdeeadd7bbdcc31d8025bc78b48` |
