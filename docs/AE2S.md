# Supergiant 原生物品接入

> 0.4 更新：选择原生升级后，未设置精确键时会对同主、活跃网进行有界缓存分页；真正的抽取和插入仍逐键耗能。下方单键说明是旧版精确模式，也适用于 0.4 的固定精确键路径。原生样板和合成供给见 [WRENCH.md](WRENCH.md)。

本模块只处理服务端单个精确物品键。内部的 `IItemHandler` 只是与调度器约定的单格视图，不是从 AE 方块读取通用物品能力。**AE 模式拒绝时不要回退到普通模式**。不枚举库存，不拆解容器，不触发自动合成，不挂载新节点，不提供流体、气体或热量转运。

## 输入依据与复核

- 只读检查整合包安装的 `AppliedEnergistics2-Supergiant-1.2.0.jar` 中的 `mcmod.info` 与 API 类签名。mod id 是 `ae2`，class major 69，SHA-256 为 `856b163a469f5985acbbe8b1eb4b4678009d9fae8ed1f886484edad1dd90f0d0`。
- [Supergiant 公开 API 说明](https://github.com/FormlessDragon/Applied-Energistics-2-Supergiant/blob/main/API_CN.md)、[StorageHelper](https://github.com/FormlessDragon/Applied-Energistics-2-Supergiant/blob/main/src/main/java/ae2/api/storage/StorageHelper.java)、[Forge 1.12.x 物品接口](https://github.com/MinecraftForge/MinecraftForge/blob/1.12.x/src/main/java/net/minecraftforge/items/IItemHandler.java) 用于了解语义。上游主分支会变，目标签名以本地实装 1.2.0 为准。
- 编译使用 GraalVM 25.0.4、上述 JAR 和本地 Cleanroom 0.6.13-alpha 开发映射 JAR（SHA-256 `8c125695da3732e16e94ead22f991fe517c7c0cbb2c1eef33dfdb6124f081782`）。第三方类只在类路径上使用，不放进本项目成品。
- 适配和测试独立编写，不使用其他物流模组的源码、字节码、文档或素材。

## 调用契约

1. 仅在加载了 `ae2` 且明确选择 AE 模式时，以目标方块朝向中继的一面、由服务端保存的放置人 UUID 和非空样品调用 `AeBridge.open`。返回 null 表示拒绝。不得公开此视图为外部能力或跨 tick 保存。
2. `GridHelper.getExposedNode(world, pos, side)` 找到该面的活跃节点。每次操作重新核对主线程、区块、方块实体、节点、网络及 `getOwningPlayerProfileId()`；未知、全零或不匹配的 UUID 均拒绝。只对直接连接节点做同所有者限制，并不代表整个网络、领地或团队已授权。两个 AE 端点若属于同一个网格，可用 `sameGrid` 排除空转。
3. `AEItemKey.of` 构建精确键，核对样品的物品、损伤值、标签和能力兼容性。按原生键允许的堆叠数限流。以 `IActionSource.ofMachine` 表示本次机器操作，不冒用在线玩家。
4. 使用 `StorageHelper.poweredInsert` / `poweredExtraction`，参数依次是网格能量服务、存储服务的 `getInventory()`、键、long 数量、操作源和 `Actionable`。模拟不预留库存或能量；实际提交量以返回值为准。插入返回已接受量，转换为调用者期望的剩余栈；提取返回实得栈。禁用同步递归。异常或越界返回必须停止并人工核对，不自动重放。跨端转移不具备原子提交或崩溃恢复保证。

## 验证边界

`AeTransferTest.main` 运行 19 项权限、模拟/提交、重入、异常和数量边界检查，再调用 `NativePowerProbe`。后者使用已安装 1.2.0 的真实耗能辅助方法，以测试专用 AEKey、库存和电源验证 6 种情况：模拟插入、部分插入、模拟提取、限电提取、断电提取与断电插入。两个入口都不启动游戏。

尚需在独立测试世界核验：客户端和专服加载、服务端放置归属、真实样品的 NBT 与能力、异主节点拒绝、不同面接入、同网回环、断网重连、卸载和重启。上述离线测试不等同于游戏实测。
