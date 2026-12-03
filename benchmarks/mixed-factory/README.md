# 1080p 混合工厂基准

在 Windows 的 GreedyCraft 1.12.2 Cleanroom 整合包中启动单人游戏，记录客户端帧间隔和集成服务器工作耗时。每条产线都要完成实际配方、消耗输入并产出可收集的成品，整场才会得到 `PASS`。

## 运行

v1.3.3 的对照保留了[阶段指标与逐台产物收支](results/v1.3.3.json)和[实机工厂截图](results/factory-1080p.png)。对已有基地做版本比较时，可先走完路线，再将同一个存档复制给两版。初次生成地形的开销可单独测量。

需要 Python 3.9 或更高版本、完整的 Windows JDK 25、可运行的整合包和支持 1920×1080 窗口的桌面。工作目录需容纳一份整合包实例、编译产物和测试存档。在仓库根目录运行下例，把路径换成本机路径。

```powershell
py -3 benchmarks/mixed-factory/run.py --dry-run --install 'D:\GreedyCraft' --jdk 'D:\jdk-25'
py -3 benchmarks/mixed-factory/run.py --install 'D:\GreedyCraft' --jdk 'D:\jdk-25' --output 'D:\Benchmarks\greedycraft-a'
```

`--dry-run` 只读取并核对输入路径、JDK、类路径、模组和 Cleanroom 的补丁条目。`--build-only` 在新的输出目录中编译探针，适合验证代码更改。脚本从所选安装提取 Minecraft、Cleanroom 的客户端补丁与 SRG 映射，离线生成编译类路径。`--jdk` 可省略，脚本依次检查包内运行时、`JAVA_HOME` 和 `PATH` 中带 `javac` 的 JDK。

正式运行会在 `--output` 下新建独立实例并调用所选安装附带的启动器。输出位置必须尚不存在，且位于安装目录和源存档之外。省略 `--output` 时会使用临时目录中的新路径。默认启动档为 `balanced`，也可指定 `--profile low60` 或 `--profile high`。

默认使用种子 `286612` 创建新的 Biomes O’ Plenty 创造世界。在不同版本间对照同一已有世界时，先关闭该世界，然后给两次运行都传入 `--world` 和同一源目录。例如在第二个命令后加 `--world 'D:\Worlds\工厂基准起点'`。脚本将它复制为隔离实例中的 `saves/gc112-mixed-factory`。探针会清理副本中 X −166 至 −72、Y 165 至 188、Z 307 至 396 的施工区并摆放工厂。每次使用不同的输出目录，保持相同的启动档、光影、帧率设置和初始缓存条件，以便比较。

## 工厂和测量阶段

| 机组 | 实际运行的工作负荷 |
| --- | --- |
| 12 座匠魂冶炼炉 | 燃料熔炼铁砂，以浇铸台或铸造盆出料，部分铁锭进入打粉机。核对铁液、铸件和末端库存。 |
| 16 台 Modular Machinery 处理机 | 8 台豆浆机和 8 台合金分解机通过 24 路 Mekanism 机械管输出。核对水、豆类、熔融原料、电能和外部储罐产物。 |
| 8 座后期锻炉 | 每条线用两座全催化剂锻炉把异钢继续加工成恒钢。8 个 Actually Additions 分配器、4 个漏斗和 16 个仓箱承担供料、缓冲和收货。持续供电通过 Forge FE 接口计量。 |
| 4 座 Extreme Reactors 反应堆 | 检查多方块组装、燃料消耗、发电，以及下游 Thermal Expansion 熔炉的用电和玻璃入箱数量。 |

进入世界后等待 220 tick，固定时间和天气，再等待 60 tick 后搭建工厂。结构有 400 tick 成形时间。测量使用以下连续阶段。

| 报告阶段 | 时长 | 观察内容 |
| --- | ---: | --- |
| `plantIdle` | 300 tick | 固定视角，已成形的工厂等待供料。 |
| `plantStationary` | 600 tick | 启动生产，固定视角观察机组。 |
| `plantWalk` | 600 tick | 生产持续，玩家沿椭圆路线经过工厂，每 4 tick 更新位置和视角。 |
| `plantBlocked` | 240 tick | 回到固定视角，部分出料路径积压。 |
| `plantRecovery` | 360 tick | 恢复输送，检查补排的物品和流体以及最终库存。 |

## 读取结果

`client.log` 位于输出目录。`instance/game/mixed-factory-results.txt` 记录每条产线的工作状态、耗料、产出和阶段统计。客户端退出后，脚本检查实际帧缓冲大小、五个阶段的 tick 数、各阶段的帧样本，以及 `PASS` 和 `END`。未通过时返回非零退出码，保留隔离实例和日志以便定位位置、舱口或配方。

- `FRAME` 报告单位为毫秒，包含均值、P95、P99、最大帧间隔、超过 50 ms 的帧数，以及按实际采样时长折算的每分钟次数。
- `TICK` 报告单位为毫秒，测量服务器 tick 的 START 至 END 事件之间的工作时间，列出均值、P95、P99、最大值和超过 50 ms 的次数。
- `COVERAGE` 每 4 个客户端 tick 检查玩家附近 5×5 区块的加载情况。`FORGE_*` 等机组记录可用于核对开始生产、首次产出、堵塞解除及最终收支。
