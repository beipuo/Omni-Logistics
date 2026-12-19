# Omni Logistics 1.0.1

面向《新星工程》Minecraft 1.12.2 的附着式物流。

## 升级与容量

| 升级 | 物品 | 流体 / mB | 能量 / RF | 最小间隔 / tick |
| --- | ---: | ---: | ---: | ---: |
| 无卡 | 64*1=64 | 6400*1=6400 | 10000*1=10000 | 20 |
| 铜 | 64*5=320 | 6400*5=32000 | 10000*5=50000 | 10 |
| 铁 | 64*10=640 | 6400*10=64000 | 10000*10=100000 | 5 |
| 金 | 64*25=1600 | 6400*25=160000 | 10000*25=250000 | 1 |
| 钻石 | 64*50=3200 | 6400*50=320000 | 10000*50=500000 | 1 |
| 下界合金 | 64*100=6400 | 6400*100=640000 | 10000*100=1000000 | 1 |
| 创造 | BigInteger | 自定义 | 自定义 | 自定义 | 1 |
 
## 扳手与节点外观

主手持网络扳手，**Shift + 滚轮**切换节点、阵列、ME 取料、复制粘贴四种模式。节点模式对空右击管理网络。复制模式右击来源保存模板，潜行右击目标选择粘贴范围。安装、阵列和模板供货详见[扳手操作](docs/WRENCH.md)。

## 传输与恢复

- 按 Logistics Networks 的同步调度思路，服务器用时间轮调度到期的发送端。接收端按网络、频道和资源索引，路线无接收者时休眠，连接变化时唤醒。失败逐步退避，成功后恢复。设备能力只在服务端主线程访问，不强加载区块。
- 支持优先级、最近、最远、均分和优先级轮转。大组分段尝试，拥堵的前排接收端不会永久挡住后续候选。ME 网格共享候选键索引，实际传输逐键校验并耗能。详见[资源端口和调度](docs/RESOURCE_PORTS.md)与[ME 接入](docs/AE2S.md)。
- [过滤器](docs/FILTERS.md)支持频道黑白名单、整合包级黑名单、HEI 样品、矿物词典、指定 NBT 和设备扫描。[配送与整组配方](docs/ROUTING_EDITOR.md)可设置槽位、接收面、保留量、目标库存、固定批次和单向频道转接。
- 只按实际接收量记账。未送完的货物由来源节点暂存，可在「工具」中确认退回。第三方设备在写入时抛错可能导致结果不明，此时暂停自动处理，避免重复投递。Minecraft 和外部能力没有跨区块原子事务，异常断电后可能需要人工核对。

## 生产构建

使用 JDK 25 运行 Gradle，在项目根目录执行以下命令。

```powershell
.\gradlew.bat clean build
```

Gradle Wrapper 9.7.1 加载 RetroFuturaGradle 2.0.3，按 Java 21 目标编译。Minecraft 1.12.2 使用 MCP stable 39。RFG 的 `reobfJar` 复用已编译的 Cleanroom 0.6.13-alpha 开发包和映射。校验任务使用 JDK 的 Class-File API 直接检查字节码。

- 生产包为 `build/libs/omnilogistics-1.0.1.jar`。带 `-dev` 的 JAR 仅供开发使用。
- 默认从本机《新星工程》mods 读取 AE2 Supergiant 1.2.5、HEI 4.38.1 和 Mekanism CE 10.0.5.222。可用 `-PmodsDir=D:/path/to/mods` 或分别用 `-PAeJar`、`-PHeiJar`、`-PMekJar` 指定位置。
- 仍需本地 Gradle 缓存中的 Cleanroom 开发包、MCP 映射、authlib 1.5.25 和旧工具 AutoRenamingTool 2.0.18。具体默认路径见 [build.gradle](build.gradle)。可通过 `-PCleanroomDev`、`-PMappings`、`-PartJar` 覆盖相应文件。映射目录应包含 fields.csv、methods.csv，以及 rfg_srgs 下的 mcp-srg.srg 和 mcp.exc。
- `verifyBuildInputs` 按 [输入摘要](gradle/inputs.properties) 核对九个文件，保留了旧工具的哈希检查。实际重映射由 RFG 执行。`check` 和 `build` 均执行 `verifyProduction`，通过 [Gradle 校验脚本](gradle/verification.gradle) 检查生产回调、类和资源清单、资源内容、贴图尺寸、模型引用、配方和语言键，并输出成品 SHA-256。

依赖缓存完整后可执行 `.\gradlew.bat --offline clean build`。构建不会启动客户端或服务器。
