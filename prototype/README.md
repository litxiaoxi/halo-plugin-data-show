# 数据展示 · 控制台页面原型

按 `DESIGN.md` 第 5 章做的三页高保真原型，视觉对齐 Halo 2.27 控制台：薄荷绿主色 `#4CCBA0`、白色侧栏、浅灰内容区、4px 圆角体系。

## 打开

直接用浏览器打开 [console.html](console.html)。可交互：切换顶部 Tab、开关启用状态、打开弹窗、复制调用地址。

也可以用 URL 参数直达某个状态：

| 状态 | URL |
|---|---|
| 类型与字段 | `console.html?tab=types` |
| 数据条目 | `console.html?tab=records` |
| 新建条目弹窗 | `console.html?tab=records&modal=record` |
| 接口 | `console.html?tab=endpoints` |
| 试调弹窗 | `console.html?tab=endpoints&modal=test` |

## 截图（1440 × 900）

| 截图 | 内容 |
|---|---|
| [01-types.png](screenshots/01-types.png) | 类型列表 + 字段编辑器（含展开的 `list` 字段配置） |
| [02-records.png](screenshots/02-records.png) | 数据条目表格（空字段灰「—」、权重、启用开关） |
| [03-record-form.png](screenshots/03-record-form.png) | 动态表单弹窗（附件选择、list 标签、默认值提示） |
| [04-endpoints.png](screenshots/04-endpoints.png) | 接口列表 + 配置详情（调用地址、参数示范） |
| [05-endpoint-test.png](screenshots/05-endpoint-test.png) | 试调弹窗（请求参数 + 彩色 JSON 响应） |

## 原型覆盖

- **类型与字段**：左类型列表 + 右字段编辑器；拖拽手柄、行内编辑、字段配置展开、字段计数、接口引用数、删除字段保留数据的提示。
- **数据条目**：类型下拉、搜索、权重排序提示、动态列、空值灰「—」、启用开关、分页、条目编辑/删除入口。
- **接口**：single / aggregate 两种模式、路径、类型、条数上限、启用状态；右侧配置详情与调用地址复制。
- **关键弹窗**：动态表单（字段由类型定义实时生成）、接口试调（状态码 / 耗时 / 体积 / JSON）。

## 与设计文档的对应

| 原型区域 | 设计文档 |
|---|---|
| 侧栏菜单「数据展示」 | 5.1 入口（`group: content`，单菜单项 + 顶部 Tabs） |
| 类型与字段 | 5.1 类型管理 |
| 数据条目 + 动态表单 | 5.2 数据管理 / `DynamicForm` |
| 接口列表 + 试调 | 5.3 接口管理 / `EndpointTester` |
| 重载后菜单仍只占一个入口 | 5.6 三个页面的布局 |

## 未覆盖（下一版可补）

- 外键 `referenceSelect` 的填写态（导航链接 → 导航分组）
- aggregate 接口的「逐组配置」编辑面板
- 新建类型 / 新建字段的抽屉或弹窗
- 浅色/深色主题切换（Halo 控制台支持 dark，原型目前只做浅色）

> 原型是静态 HTML，不接真实 API；数据为演示样例。