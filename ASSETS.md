# Omni Logistics 美术资源

## 节点

物品模型的十二条棱覆盖 16×16×16，Gradle 从 `models/item/clip.json` 读取统一棱宽。世界模型沿设备六面绘制 2/16 格宽的色带，向外偏移 0.001 格。相接且截面匹配的可见节点省略接缝，凹角保留。框架默认钢蓝色，选取范围包含中心。物品使用 `textures/blocks/relay_side.png`，挂载框架从升级卡材质 `textures/entity/clip_frame.png` 取固定亮色纹素并按状态着色。

## 界面

`textures/gui/` 中的 20 张完整 PNG 以原始尺寸显示。固定背景、分区、背包和过滤槽随页面一起加载。11 张 `node_*.png` 对应节点主界面和子页面。其余页面分别用于控制台、过滤器、矿词典与 NBT 条件、背包、扫描、网络选择、配送和配方。

`widgets.png` 提供可变尺寸控件、焦点与选择状态、方向箭头和状态标记。文字、物品与动态状态由客户端叠加。更改布局请同步调整命中区域和 `gradle/verification.gradle` 内对应的尺寸。

配色参考 [Minecraft 官网组件色板](https://www.minecraft.net/webui/mc-components.min.css)。界面采用自制的 Ore UI 风格资源，未引入官方 Web 运行库。
