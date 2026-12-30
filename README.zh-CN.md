# 蓝图库增强 · Too Many Schem

**[中文图文速查](docs/guide.zh-CN.md) · [English](README.md) · [English guide](docs/guide.md)**

在 Mindustry 原有蓝图库里查找、编辑和整理蓝图。打开详情就能改分类器、处理器和连接，再保存副本，无需在地图上找空地。

**Mindustry 160.9 桌面版 · 简体中文和英语**

作者 **欧米茄 / oMega**

![蓝图详情中的桥接连线与建造面板](docs/screenshots/zh/editor.png)

## 使用

从 [Releases](https://github.com/oMega-233/Too-Many-Schem/releases) 下载 `too-many-schem.jar` 后导入。仅需在自己的桌面客户端安装。

从旧版 Schematic Library 升级时请替换旧 JAR，两版沿用同一 MOD ID。首次批量修改或合并前建议备份蓝图。升级时保留游戏数据目录中的 `schematic-library/`，以便撤销以前的操作。

## 蓝图库

- **查找**　搜索名称、描述或标签。勾选「信息板」或「Mlog」可搜正文。点标签旁的铅笔可设置默认隐藏。
- **筛选**　左键包含方块，右键排除。长按方块或点已选图标可以调数量。
- **批量操作**　默认选中全部匹配项，金框表示已选。单击或拖动调整选择，修改标签、旋转核心布局、按蓝图名重命名文件或擦除方块。先预览，再确认，Ctrl+Z 整批撤销。
- **详情**　点卡片左上角的 ⓘ 进入静态编辑。Ctrl+S 保存，Ctrl+Shift+S 另存。单张蓝图只改标签会直接保存，无法撤销。依赖运行中世界的逻辑绘图可能无法预览。

![标签、批量操作和右下角的方块筛选](docs/screenshots/zh/browser.png)

## 主菜单 → 数据库

| 入口 | 操作 |
| --- | --- |
| 蓝图查重 | 勾选即忽略。划线眼睛旁是被忽略的差异数，金色 +N 是额外方块数。 |
| 合并蓝图库 | 在两侧之间选择，或「直接加入」保留双方。先核对合并预览，确认后写入目标库。传入库始终只读。 |
| 操作历史 | 恢复单张归档蓝图，或撤销整次保存、批量操作和合并。支持重启后恢复。 |

在 **设置 → 蓝图库增强** 中切换功能，重启游戏后生效。若同时启用独立的 Schematic Clipboard & Save Retry，它会接管剪贴板和命名重试。

[构建和贡献说明](README.md#build-and-contribute) · [GPL-3.0-only](LICENSE) · [第三方声明](THIRD_PARTY.md)
