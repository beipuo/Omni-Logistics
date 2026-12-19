# Omni Logistics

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

节点沿设备六面包覆，边宽为 2/16 格，相邻且截面匹配的可见节点自动合并边框。空闲时十二条棱统一为钢蓝色，接收和发送时前方两条竖棱分别亮青色和橙色。节点和复制模式可瞄准整个方块操作，阵列和 ME 取料模式仍直接指向设备。

## 传输与恢复

- 按 Logistics Networks 的同步调度思路，服务器用时间轮调度到期的发送端。接收端按网络、频道和资源索引，路线无接收者时休眠，连接变化时唤醒。失败逐步退避，成功后恢复。设备能力只在服务端主线程访问，不强加载区块。
- 支持优先级、最近、最远、均分和优先级轮转。大组分段尝试，拥堵的前排接收端不会永久挡住后续候选。ME 网格共享候选键索引，实际传输逐键校验并耗能。详见[资源端口和调度](docs/RESOURCE_PORTS.md)与[ME 接入](docs/AE2S.md)。
- [过滤器](docs/FILTERS.md)支持频道黑白名单、整合包级黑名单、HEI 样品、矿物词典、指定 NBT 和设备扫描。[配送与整组配方](docs/ROUTING_EDITOR.md)可设置槽位、接收面、保留量、目标库存、固定批次和单向频道转接。
- 只按实际接收量记账。未送完的货物由来源节点暂存，可在「工具」中确认退回。第三方设备在写入时抛错可能导致结果不明，此时暂停自动处理，避免重复投递。Minecraft 和外部能力没有跨区块原子事务，异常断电后可能需要人工核对。

## 生产构建

使用 JDK 25 和 Gradle Wrapper，Omni 编译目标为 Java 21。MCPForge ModDev 2.0.185-legacy 负责准备 Cleanroom 0.6.13-alpha、Minecraft 1.12.2 的 MCP stable 39 映射以及生产重映射。版本号统一在 `gradle.properties` 的 `mod_version` 中设置。

将下列正式版 JAR 放入项目根目录的 `libs/`，或通过 `-PmodsDir=D:/path/to/mods` 指定目录。

- `AppliedEnergistics2-Supergiant-1.2.5.jar`
- `HadEnoughItems_1.12.2-4.38.1.jar`
- `Mekanism-CE-Unofficial-All-10.0.5.222.jar`

AE2 使用 `modImplementation`，HEI 和 Mekanism 使用 `modCompileOnly`。三者都不会被打进成品。使用已反混淆的开发包时，分别传入 `-Pae2sDev`、`-PheiDev` 或 `-PmekDev`，并提供相应的 `-Pae2sDevSha256`、`-PheiDevSha256` 或 `-PmekDevSha256`。

```powershell
.\gradlew.bat clean assemble verifyProduction
```

`verifyBuildInputs` 依据 [输入摘要](gradle/inputs.properties) 核对本地正式版依赖。`verifyProduction` 检查回调、归档清单、版本替换、贴图尺寸、模型引用、配方和语言键。生产包位于 `build/libs/omnilogistics-<版本>.jar`。带 `-dev` 的文件仅用于开发。
