# Nova 工业资源端口

本轮新增的资源模式只接整合包已经提供的原生接口：Forge 流体与 FE、Mekanism CE 气体、AE2S 流体。不装新模组，不接 Mana、Heat 或 Soul，也不把不同资源互相转换。所有 API 以整合包现有 JAR 的公共签名核验，使用本地 Cleanroom 0.6.13-alpha 开发映射和 GraalVM 25 编译。

| 资源 | 接口与限制 |
| --- | --- |
| Forge 流体 | `FLUID_HANDLER_CAPABILITY`。未指定流体时用 `drain(int,false)` 预览；指定流体时按注册名查找槽内变体，以带完整 NBT 的精确样品模拟。提交用 `drain(FluidStack,true)` 指定注册名及完整 NBT；`fill` 按实收量结算。 |
| FE | `CapabilityEnergy.ENERGY`；`IEnergyStorage.extractEnergy/receiveEnergy` 的布尔值为 simulate，和流体的 doTransfer 相反；只使用 FE 的整数单位。 |
| Mek CE 气体 | 实装 `Mekanism-CE-Unofficial-All-10.0.5.222.jar`，mod id `mekanism`，SHA-256 `932d06d5a8b557d1a7fa787dca05a6bb952beb043398bb3ee5117d7e721d91ca`。由 `Capabilities.GAS_HANDLER_CAPABILITY` 取得 `IGasHandler`，使用气体注册名筛选和持久化，指定气体时不预览普通抽气；只有 `IExtendedGasHandler` 或 `ISidedGasHandler` 能按指定气体提交提取，旧版只实现 `IGasHandler` 的端口仅支持接收。 |
| AE2S 流体 | 实装 1.2.0 的 `AEFluidKey` 和 `StorageHelper.poweredInsert/poweredExtraction`。输入 Forge 流体注册名，仅支持无标签的精确键，单位 mB；不使用通用 Forge 流体能力代替 AE 网格。复用 AE2S 的主线程、活动节点、同放置人 UUID、同网格检查。 |

## 数量与身份

资源记录由介质 `Type` 和正整数 `Amount` 组成，流体/气体还包括 `Id`，Forge 流体会额外复制存在的 `Tag`。不能把未知注册名当作空记录：注册缺失时不接收、不转换，记录由中继保管。预览值不是承诺；提交按实收/实取核算。按单次额度投递时，只从余额减去实际接收量，未尝试发送的部分也留在原记录。每次操作前重新获取同一侧能力，方块、区块或网格不可用时停止操作。两个资源端口之间没有共同事务；第三方能力若在抛错前已改动状态，只能停机人工核对，不自动重放。能力暴露也不保证外部领地插件允许远程操作。

## 原始来源

- [Forge 1.12.x IFluidHandler](https://github.com/MinecraftForge/MinecraftForge/blob/1.12.x/src/main/java/net/minecraftforge/fluids/capability/IFluidHandler.java)
- [Forge 1.12.x IEnergyStorage](https://github.com/MinecraftForge/MinecraftForge/blob/1.12.x/src/main/java/net/minecraftforge/energy/IEnergyStorage.java)
- [Mekanism CE Unofficial 发布页](https://www.curseforge.com/minecraft/mc-mods/mekanism-ce-unofficial)
- [Supergiant API](https://github.com/FormlessDragon/Applied-Energistics-2-Supergiant/blob/main/API_CN.md)

新适配代码独立编写，没有引用其他物流产品素材、文档、源码或字节码。没有启动游戏、安装 JAR 或修改存档。实际不同侧配置、跨端断开恢复与专服运行仍未做实机验证。
