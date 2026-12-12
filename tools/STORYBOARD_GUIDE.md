# 问天（Tianwen）分镜与 Studio 编写速查

## 1. 启动工作台
- Windows 双击 `tools/start_editor.bat`，或在工程根目录执行：
  ```powershell
  python tools/tianwen_studio.py
  ```
- 打开浏览器访问 `http://127.0.0.1:12218/`，支持：
  - `Ctrl+S` 保存章节并自动同步 `zh_cn.json` / `en_us.json`
  - `Ctrl+Z` / `Ctrl+Y` 撤销与重做（或点击顶栏 `↶` / `↷`）
  - 左侧步骤列表支持 **复制 `⧉`** 与 **拖拽调序**
  - 右侧面板支持 `world_2d` 模板套用、小纸人/射线/特效/范围结构化编辑，以及主画布 **`🧱 2D布景`** 模式直点放置（滚轮缩放、右键平移、双击复位）

---

## 2. HexParse / Markdown 分镜快速语法

点击顶栏 **`✎ 分镜 / HexParse`**，可直接粘贴纯文本草稿批量生成步骤（也可导出已有章节为 Markdown 分镜）。

### 完整 10 行示例
```markdown
---
slug: raycast_quick_demo
title: 射线定位入门
subtitle: 用两步求出命中方块旁边的空气格
category: spells
icon: minecraft:spyglass
default_stage: world_2d
clear_before: false
---

## ① 拿到眼部位置与视线
@template pillar_range
@callout anchor=entity:caster color=#64C8FF
get_caster # 压入施法者实体
entity_pos/eye # 转为眼部坐标
get_caster get_entity_look # 读取单位视线向量
2dup # 复制一份留给法向量查询

## ② 命中并求外侧空气格
@callout anchor=block:6,2 color=#FECBE6
@peek raycast indices=0,1 # 射线命中石柱 (6, 2, 0)
@push vec:{6, 2, 0} # 命中坐标落栈
rotate_reverse
@peek raycast/axis indices=0,1 # 取表面外法向量 (-1, 0, 0)
@push vec:{-1, 0, 0} # 法向量落栈
add # 相加得到表面空气格 (5, 2, 0)
@peek conjure_light index=0 # 在空气格点亮光源！

@card 核心原理 :: 弓箭手返回实心方块内部坐标，加上建筑师提供的表面外法向量后，才刚好落在紧邻表面的空气里。 | iotas: pattern:hexcasting:raycast, pattern:hexcasting:raycast/axis, pattern:hexcasting:add
```

### 常用指令速查
| 语法 | 说明 |
|---|---|
| `## 小节名` 或 `## 中文 \| EN` | 为下一条步骤开启章节分组 |
| `get_caster` / `意识之精思` | 写动作（支持完整 ID、短名、中文名、英文名；一行可写多个） |
| `{` / `}` / `\` | 内省、反思、考察 |
| `num_4` / `num_-3` / `num_0.5` | 自动编码成准确的「数字之精思」笔画（不可精确编码的自动回退 `@push`） |
| `mask_v` / `mask_-v-` | 自动编码成准确的「簿记员之策略」`pattern` + `start_dir` |
| `# 提示文本` | 附在行尾，自动为该行最后一步生成浮动提示 `callout` |
| `@stage <hex_grid\|world_2d\|interaction_2d>` | 为下一步切换舞台 |
| `@template <id>` | 套用内置 `world_2d` 模板并切换为 `world_2d` |
| `@note 中文 \| EN` | 插入纯讲解暂停节点 |
| `@push <iota表达式> # 提示` | 插入直接压栈步骤（如 `double:3`、`vec:{1,2,3}`、`iota:xxx.json`） |
| `@peek <action> indices=0,1 # 提示` | 消耗指定栈顶元素演示法术效果 |
| `@clear` | 清空画布旧图案 / 2D 舞台 |
| `@callout anchor=<...> color=#... pause=true` | 设定下一步浮窗锚点与颜色 |
| `@card 标题 :: 正文 \| iotas: ...` | 添加右侧「札记」卡片 |

---

## 3. 内置 `world_2d` 舞台模板与浮窗锚点

### 4 套内置模板
- `flat_slate`：平整石板地面 + 右向施法者（适合基础概念与施法演示）
- `pillar_range`：石板地 + 背景深板岩/紫晶装饰 + 右侧石砖柱 + 悦灵（适合射线、构光、取面法向）
- `amethyst_ground`：母岩地面 + 施法者 + 僵尸目标（适合爆炸、范围检测、攻击法术）
- `circle_floor`：石板地 + 促动石与石板链（适合法术环、分合石、媒质池、塑界卫道石）

### `callout.anchor` 锚点对照
| 锚点 | 说明 | 附加参数 |
|---|---|---|
| `canvas` | 指向舞台中央 | 无 |
| `stack` | 指向左侧思维栈第 N 格（栈顶=0） | `anchor_index`（如 `stack:0`） |
| `hud` | 指向左下角映像/括号提示区 | 无 |
| `coord` | `hex_grid` 中指向六角网格坐标 `(q, r)` | `anchor_q`, `anchor_r` |
| `block` | `world_2d` 中指向世界方块 `(x, y)` | `anchor_q`, `anchor_r`（如 `block:5,2`） |
| `entity:<id>` | `world_2d` 中指向指定 ID 的小纸人 | 如 `entity:caster`、`entity:target` |

---

## 4. 工程校验与语言键清理
- 点击 Studio 顶栏 **`✓ 校验工程`**，或命令行执行：
  ```powershell
  python -c "import sys, json; sys.path.insert(0, 'tools'); import tianwen_studio as ts; print(json.dumps(ts.run_validation(), ensure_ascii=False, indent=2))"
  ```
- 校验器会检查：
  1. `zh_cn.json` 与 `en_us.json` 键名 1:1 对等及未翻译英文键；
  2. 所有 `Action ID`、废弃字段（`iota` / `custom_pattern`）、无效 `peek+push`；
  3. 所有 `push` 与 `inline_iotas` 便携表达式语法；
  4. `world_2d` 实体/区域标签键与 `entity:<id>` 浮窗锚点有效性；
  5. `scripts/validate_truth_crystals.py` 全量谜题/贴图/战利品表校验。
- 若存在旧场景遗留的孤儿 `hexponder.scene.*` 键，可在校验弹窗内点击 **`🧹 一键清理孤儿翻译键`**。
