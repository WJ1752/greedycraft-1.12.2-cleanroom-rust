# AE2 新建方块方向同步修复

适用于包内 `appliedenergistics2-rv6-stable-7.jar`。原始 JAR 的 SHA-256 为 `e7f7fbf6caaf6206dbd958fb8f9185f874a405289e62ae3e97209b455a89fb1a`。

`AEBaseTile` 构造时将 `up` 与 `forward` 设为 null。已有 `getUp()` 和 `getForward()` 分别提供 UP 与 NORTH 默认方向。`writeToStream` 直接读取这两个字段会使新生成的 Sky Stone Chest 在区块同步时抛出异常，并写出不完整的同步数据。

补丁仅将该方法中的两次 `GETFIELD` 改为调用对应的已有 getter。方向字节的编码、其他数据、方块注册和依赖均沿用原实现。原始类 SHA-256 与两个精确匹配是构建前置条件，输入不同或已应用补丁时会拒绝构建。

## 重建

在仓库根目录运行，输入须为未应用本补丁的原始 JAR。JDK 21 或更高版本可用于编译补丁工具，游戏类保留原有字节码版本。

```powershell
py -3 patches/ae2-orientation/build.py --input 'original/appliedenergistics2-rv6-stable-7.jar' --output 'instance/game/mods/appliedenergistics2-rv6-stable-7.jar' --jdk 'F:/java21'
```

构建复用 `patches/JeiFoamPatchIO.java`，对输出类的所有方法运行 ASM BasicVerifier。打包时逐条保留原 ZIP 项，仅允许 `appeng/tile/AEBaseTile.class` 的内容变化，输出 JAR 与替换类的 SHA-256 会打印到标准输出。

当前产物的 JAR SHA-256 为 `918f05153b6f0d464830c725f6976b016270897ccb31eab023584e3ae18f55f1`，替换类 SHA-256 为 `01e8c2fac3a768bd036385f4d225dbe2e2f9add24b4fcc4256a2c8b05707f6b0`。静态反汇编确认 `writeToStream` 各调用一次 `getUp()` 与 `getForward()`，类字节码版本保持 Java 8。

## 定向验收

`network-structures/ae2/sky-stone-chest-sync` 在真实世界中新放置两个 Sky Stone Chest，确认源 tile 的原始方向字段为 null，再通过原生更新标签与更新包验证默认方向数据完整且可回读，并验证显式方向的往返同步。该用例与 `network-structures/ae2/spatial-io` 在统一可见客户端中补测。空间 IO 的 Chunk HashMap 兼容另由 StellarCore 的 `ChunkTileEntityMapImprovements=false` 处理。
