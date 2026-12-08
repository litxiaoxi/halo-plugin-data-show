# 数据展示（show-data）

Halo 2.27 插件：**让 AI 生成的静态页面变得可维护**。数据类型、字段、条目与公开接口都可在后台配置；增删改数据条目时仅需在控制台修改，**无需改动 HTML 代码**。

- 站点：<https://litx.cn>
- 作者：Litx
- 仓库：<https://github.com/litxiaoxi/halo-plugin-data-show>
- 本地开发端口：**8096**（固定）

## 业务背景

Halo 站点里总有一批「简单、多变、只属于本站」的展示数据：首页的视频墙、友情链接、作品集、团队成员、服务价格、站点公告……它们往往被直接写进独立页面的 HTML 或主题模板。一旦需要维护，就要：

- 打开控制台，在几千行 HTML 里找到目标那一行，改错风险高；
- 上传附件后手工复制 URL，再回到页面替换；
- 调整顺序要移动整段 HTML；
- 临时下架只能删掉，恢复时要重写；
- 每加一类新的展示内容，都得找开发者写一次接口。

这些内容的共同点是：结构简单、更新频繁、最终由前台渲染，但不应该和页面源码绑死。

本插件把它们抽象为「**类型 → 字段 → 条目 → 公开接口**」四层配置：

| 概念 | 作用 |
| --- | --- |
| 类型（ShowType） | 定义一类数据长什么样：有哪些字段、控件、校验和默认值 |
| 字段（FieldDef） | 类型下的单个字段；增删字段只改配置，不动代码 |
| 条目（ShowRecord） | 真实数据，后台按类型动态生成表单维护 |
| 接口（ShowEndpoint） | 决定前台能取到哪些字段、多少条、怎么排序 |

定位是**通用的展示数据管理底座**，而不是某个页面的专用接口：加一类新展示内容，在后台建类型、配字段、建接口即可，无需改代码或重装插件。

**边界**：插件只负责「数据的值与形状」，不负责「数据怎么展示」——组件、动画、布局仍归前台页面。它也不适合需要多表事务、深层嵌套对象或复杂查询的内容，那些应当交给专门的插件或数据模型。

改造前后：

| 操作 | 写死在页面里 | 使用本插件 |
| --- | --- | --- |
| 改一条标题 | 改 HTML + 回归验证 | 后台改输入框，保存即生效 |
| 换图片 / 视频 | 传附件 → 复制地址 → 改 HTML | 后台点选附件，自动带出地址 |
| 调整顺序 | 移动整段 HTML | 改权重数字 |
| 临时下架 | 删除 HTML，恢复要重写 | 关闭「启用」开关，随时恢复 |
| 新增一类展示内容 | 找开发者写代码 | 后台新建类型 + 字段 + 接口 |

## 功能

- **类型与字段**：后台新建类型，拖拽/上下移动字段，配置控件类型、列表元素类型、默认值、选项、列表分隔符、外键目标。
- **数据条目**：按类型维护条目；动态表单按字段定义实时生成；附件选择、标签多值、外键选择、权重与启用开关。
- **分组归类**：独立维护类型分组（名称、排序、说明），类型按分组在控制台归类展示；重命名分组会同步刷新所属类型。
- **条目上限**：类型可设置最多条目数（留空不限）；设为 1 即成为只保留一份的站点配置。调低上限不会删除已有条目，只阻止继续新建。
- **公开接口**：后台配置 `single` / `aggregate` 两种接口，前台通过一条固定路由访问：
  ```text
  GET /apis/api.show-data.halo.run/v1alpha1/showData/{path}
  ```
- **首屏数据（一次请求）**：页面用 `<div data-show-data="showVideos" hidden></div>` 声明接口，插件把数据注入同一次页面响应的 `<head>`；页面脚本优先读注入结果，缺失时匿名 fetch 回退。标准独立页、文章和 AI 页面构建器页面都支持。
- **数据质量**：空值合法、错值不合法；`number/date/select/boolean` 保留格式校验；引用完整性与删除保护。
- **通用性**：4 个固定模型（ShowType / ShowGroup / ShowRecord / ShowEndpoint）支撑任意类型；字段增删只改数据。

## 环境要求

| 依赖 | 版本 |
| --- | --- |
| Halo | >= 2.27.0 |
| Java | 21 |
| Node.js | >= 22.12.0 |
| pnpm | 10.x（`corepack enable` 可自动启用） |
| MCP Server（可选） | >= 1.3.0 & < 2.0.0 |

## 安装

```bash
./gradlew build
```

产物在 `build/libs/show-data-1.0.2.jar`，在 Halo 控制台「插件 → 安装」上传并启用。

## 使用方法

控制台左侧「数据展示」，页面分三个 Tab：**类型与字段**、**数据条目**、**接口**。完整链路是：

```text
新建类型 → 配置字段 → 录入条目 → 创建公开接口 → 页面声明 marker + 读取首屏注入（缺失时 fetch 回退）
```

### 第一步：新建类型与字段

进入「类型与字段」→「新建类型」，填写：

- **slug**：类型的关联键（小写字母/数字/连字符），记录、接口和引用字段都靠它关联；无引用时可修改；
- **显示名 / 描述**：仅用于控制台展示；
- **分组**：控制台归类用，可先在「类型分组」中维护名称、排序和说明；
- **条目上限**：1–1000，留空不限；设为 1 时可当作「只保留一份」的站点配置。调低上限不会删除已有条目。

然后在字段编辑器里逐项添加：

| 配置项 | 说明 |
| --- | --- |
| `key` | 字段标识，类型内唯一；已有条目后锁定 |
| `label` | 表单与列表显示的字段名 |
| 控件类型 | 见下方控件表 |
| 默认值 | 新建条目时自动写入；提交空字符串表示主动清空 |
| 选项 | 仅 `select`，每行一个值 |
| 元素类型 | 仅 `list`，决定数组元素按什么类型输出 |
| 列表分隔符 | 仅列表字段，属于存储格式；已有条目后锁定 |
| 引用类型 | 仅 `reference`，指定目标类型 |

支持的控件类型：

| 类型 | 用途 | 说明 |
| --- | --- | --- |
| `text` | 单行文本 | 默认控件 |
| `textarea` | 多行文本 | |
| `number` | 数字 | 校验数字格式；公开输出仍为字符串 |
| `date` | 日期 | `yyyy-MM-dd` |
| `url` | 链接 | 适合外链地址 |
| `image` / `video` | 图片 / 视频 | 从附件库选择或上传，保存附件地址 |
| `select` | 下拉选择 | 值必须属于配置的选项 |
| `boolean` | 开关 | 存 `true` / `false` |
| `color` | 颜色 | `#RRGGBB` |
| `list` | 多值 | 输出数组；元素类型由 `itemType` 决定（文本/数字/日期/链接/图片/视频/颜色/开关/下拉） |
| `list_image` | 多值图片 | 旧类型，等价于 `list + itemType=image` |
| `reference` | 关联其他类型 | 单选或多选；可用 `expand` 展开为 `{name, fields}` |

字段顺序可上下调整；删除字段只影响公开输出，不会删除旧记录里的历史值。

### 第二步：录入条目

「数据条目」→ 选择类型 →「新建」。表单按字段定义实时生成：

- 空值合法，只校验格式：数字、`yyyy-MM-dd`、选项范围、`true/false`；
- 权重默认 100，数值越小越靠前；
- 「启用」开关决定它是否出现在公开接口中，关闭即可临时下架；
- 引用字段会校验目标条目存在，被其他条目引用的记录不能删除；
- 类型设置条目上限后，超过上限无法新建；已有条目不受影响。

### 第三步：创建公开接口

「接口」→「新建接口」。所有接口共用同一条物理路由：

```text
GET /apis/api.show-data.halo.run/v1alpha1/showData/{path}
```

| 配置 | 说明 |
| --- | --- |
| `path` | 调用路径，大小写不敏感唯一 |
| 模式 | `single` 返回单个类型；`aggregate` 一次返回最多 6 个分组，每组绑定一个类型 |
| 返回字段 | 白名单；留空返回该类型全部字段；`extras.<key>` 可单独放行扩展值 |
| 分组 `limit` / 排序 | aggregate 每组独立条数（默认 100）与排序 |
| `maxLimit` | 单次返回上限，1–200，默认 100 |
| 允许排序 | 开启后调用方可传 `sort=weight.desc`；默认 `weight.asc` |
| 启用 | 关闭后接口返回 404 |

保存后接口详情会显示调用地址；内置「试调」以**匿名身份**请求，可看到真实状态码、`Cache-Control` 和响应内容，用来验证权限配置。

### 首屏数据：把数据放进第一次页面响应

页面里声明要用的接口（放在 HTML 任意位置，`hidden` 避免占位）：

```html
<div data-show-data="showVideos" data-limit="12" hidden></div>
```

- `data-show-data`：接口 `path`（属性名与 `path` 都大小写不敏感；同一接口只取第一次声明）
- 可选 `data-limit` / `data-offset`：`single` 作用于整个列表，`aggregate` 作用于每个分组
- 可选 `data-sort`：接口允许排序时生效，`aggregate` 同时作用于每个分组
- 可选 `data-expand`：展开引用字段，参数与公开接口一致

插件会在主题 `<head>` 注入：

```html
<script type="application/json" id="show-data-payload">
{"showVideos":{...},"_errors":{...}}
</script>
```

页面脚本优先读取它，缺失时再匿名 fetch。`showData()` 始终返回 Promise，注入结果和 fetch 结果用法一致：

```js
async function showData(path) {
  const el = document.getElementById("show-data-payload");
  if (el) {
    const payload = JSON.parse(el.textContent);
    if (payload[path]) return payload[path];
    if (payload._errors?.[path]) throw new Error(payload._errors[path]);
  }
  const res = await fetch(`/apis/api.show-data.halo.run/v1alpha1/showData/${path}`,
    { credentials: "omit" });
  if (!res.ok) throw new Error(String(res.status));
  return res.json();
}

// const data = await showData("showVideos");
```

- 插件未启用、旧快照或非 HTML 响应时自动回退到 fetch，页面不会白屏。
- 只注入页面明确声明的接口，不会把全部数据塞进每个页面。单页最多 20 个接口，最多 4 个并发组装，单接口和整页均约 5 秒超时。
- 单个接口失败或超时会写入 `_errors`（如 `endpoint_not_found` / `timeout` / `payload_too_large`），其它接口仍正常注入；总 payload 超过 1MB 时按响应体从大到小丢弃并写入 `_errors`，不会整页清空。
- 分页、搜索、无限滚动等动态场景继续使用下面的公开接口 fetch。

### 第四步：前台取数

single：

```js
const res = await fetch(
  "/apis/api.show-data.halo.run/v1alpha1/showData/showVideos?limit=20&sort=weight.asc"
);
const data = await res.json();
// {
//   "path": "showVideos", "mode": "single", "type": "video", "total": 3,
//   "items": [{ "name": "rec-a1b2c3d4", "weight": 10, "fields": { ... } }]
// }
```

aggregate：

```js
const res = await fetch(
  "/apis/api.show-data.halo.run/v1alpha1/showData/showCollection?groups.music.limit=5"
);
const { groups } = await res.json();
// groups.music = { "type": "music", "total": 12, "items": [...] }
```

请求参数：

| 参数 | 适用 | 说明 |
| --- | --- | --- |
| `limit` / `offset` | single | 条数与偏移，默认 `100` / `0`，受 `maxLimit` 限制 |
| `sort` | 两者 | `weight.asc`（默认）或 `weight.desc`；aggregate 作用于所有分组，接口未允许排序时忽略 |
| `groups.<key>.limit` / `.offset` / `.sort` | aggregate | 分组级条数、偏移与排序（优先于全局 `sort`） |
| `expand` | 两者 | 展开引用字段，逗号分隔，最多 3 个字段，仅展开一层 |

```bash
# 展开外键
curl 'http://localhost:8096/apis/api.show-data.halo.run/v1alpha1/showData/showNav?expand=group'
```

响应规则：

- 只输出「当前类型字段定义 ∩ 条目值」；已删除字段的历史值不输出；
- 列表字段输出数组，元素按 `itemType` 转换（数字 → JSON 数字、布尔 → 布尔，其余字符串）；普通标量字段一律输出字符串；
- `extras` 只有白名单 `extras.<key>` 才输出；
- 停用的接口 404、停用的类型 422、停用的条目不出现在结果里；
- `Cache-Control: public, max-age=0, must-revalidate`，后台修改后刷新即可看到。

### 典型用法

| 场景 | 配置要点 |
| --- | --- |
| 视频 / 图片墙 | `video` / `image` 字段 + `list` 标签；single 接口 + 权重排序 |
| 友情链接 | `url` + `image`(logo) + 描述；single 接口 |
| 站点公告 / 配置 | 条目上限设为 1；single 接口只放需要的字段 |
| 首页多个区块 | aggregate 接口，一个请求返回最多 6 个分组 |
| 导航菜单 | `reference` 关联分组类型；调用时 `expand=group` |

## 本地开发

本仓库自带隔离的 Halo 开发环境（`.tools/` 已被 gitignore，不会进仓库）：

```bash
# 1. 准备 halo.jar（本机可复制相邻项目的 Halo 2.27.x）
mkdir -p .tools/halo
cp ../halo-plugin-palette-nav/.tools/halo/halo.jar .tools/halo/halo.jar

# 2. 构建插件（包含 UI）
./gradlew build

# 3. 启动 Halo（H2、端口 8096、admin/admin123）
bash scripts/dev.sh
```

- Halo：<http://localhost:8096>
- 控制台：<http://localhost:8096/console/show-data/types>
- 开发库：`.tools/halo-data`（H2，独立于线上数据）
- 账号：`admin` / `admin123`

> Dev 模式从 `build/classes/java/main` 与 `build/resources/main` 加载插件。改完 Java 代码执行 `./gradlew classes` 后需**重启 Halo**：停用/启用只会重建 Spring 上下文，不会刷新已加载的插件类加载器。只改 UI 资源时可停用/启用插件重载。

## 权限

- 公开：`api.show-data.halo.run/showData` 的 `get/list`，聚合到 `anonymous` 与 `authenticated`。
- 管理：`editor` 及以上可管理类型/分组/条目/接口；**所有写/删都走 console 端点**（类型与字段校验、路径唯一、引用完整性与删除保护），标准 CRUD 对四类资源均只读，避免绕过校验。

## MCP 工具（可选）

插件通过 [Halo MCP Server](https://github.com/halo-dev/plugin-mcp-server) 的 Provider API 暴露工具。MCP Server 未安装时插件照常运行；安装并启用后，工具会自动出现在控制台「工具 → MCP 服务」中。

`plugin.yaml` 将 MCP Server 声明为可选依赖：

```yaml
pluginDependencies:
  mcp-server?: ">=1.3.0 & <2.0.0"
```

| 工具 | 作用 |
| --- | --- |
| `list_types` / `get_type` | 查看类型、字段定义与记录数量 |
| `create_type` | 新建类型及字段；metadata.name 由 slug 自动生成并避让重名 |
| `update_type` | 更新类型；`fields` 整组替换，`newSlug` 仅在无引用时可用 |
| `delete_type` | 删除类型；仍有记录、接口或字段引用时拒绝 |
| `list_groups` / `get_group` | 查看类型分组、排序及已分配的类型 |
| `create_group` | 新建类型分组；分组名唯一 |
| `update_group` | 更新分组；重命名会同步改写所属类型，`null` 可清除说明/排序 |
| `delete_group` | 删除分组；仍有类型属于该分组时拒绝 |
| `list_records` / `get_record` | 按类型、状态、关键字查询条目 |
| `create_record` | 新建条目；数字/布尔/数组会按字段类型转换后校验 |
| `update_record` | 合并更新条目；`null` 表示删除该字段值 |
| `delete_record` | 删除条目；被其他记录引用时拒绝 |
| `list_endpoints` / `get_endpoint` | 查看公开接口、分组、字段白名单、限制与启用状态 |
| `create_endpoint` | 新建 single / aggregate 接口；校验路径、类型、分组与返回字段 |
| `update_endpoint` | 更新接口；`fields`/`groups` 整组替换，`newPath` 可改路径 |
| `delete_endpoint` | 删除接口；只删公开路由配置，不动记录和类型 |
| `get_public_data` | 按公开接口的组装规则返回数据，用于预览站点输出 |

- 工具协议名由 MCP Server 加上插件前缀，例如 `show-data__list_records`。
- 先安装并启用 MCP Server，再启用/重启本插件；否则插件类加载器看不到可选依赖的 API。后装 MCP Server 时同理。
- 所有工具要求已认证的访问密钥；工具白名单是主要授权边界，创建密钥时需要勾选 `数据展示` 分类下的工具。
- 类型写入复用 `TypeWriteService`：字段 key 唯一/保留字、字段配置（`maxItems`、默认值、select 选项）、`maxRecords`（1–1000，null 不限）、slug 唯一性、引用目标、删除保护与 slug 改名校验都和控制台一致；已有记录时修改字段 key 会被拒绝；`update_type.fields` 是整组替换，不是合并。
- 条目创建复用 `RecordValidator`：超过类型 `maxRecords` 时返回 409 `record_limit_reached`，MCP 与控制台行为一致。
- 接口写入复用 `EndpointWriteService`：路径大小写不敏感唯一、类型存在、返回字段属于对应类型、aggregate 分组 key/类型合法且最多 6 组、`maxLimit`/`limit` 在 1–200。
- 分组写入复用 `GroupWriteService`：分组名唯一、重命名同步类型、仍有类型时拒绝删除。
- `get_type` 返回 `recordCount`、`endpointCount`、`fieldReferenceCount`，可用于判断删除或改 slug 是否安全。
- MCP API 使用 `compileOnly` 依赖，**不会打进插件 jar**；Provider 通过 `@ConditionalOnClass` 条件注册。

## 截图

![类型与字段](docs/screenshots/console-types.png)

![数据条目](docs/screenshots/console-records.png)

![动态表单](docs/screenshots/console-record-form.png)

![接口管理](docs/screenshots/console-endpoints.png)

![接口试调](docs/screenshots/console-tester.png)

## 已知边界（v1）

- 动态表单使用 Halo 组件 + 原生控件渲染，不依赖 FormKit schema（字段集是数据驱动的，附件/列表/外键需要自定义控件）。
- 原生输入框必须放在 `.sd-page` 内：Halo 控制台的全局表单重置会以更高优先级清掉 `input[type=text|number|date]` 的边框，`console.css` 依赖该作用域覆盖。
- 手机宽度（≤480px）下记录表会收起封面与扩展字段列，只保留标题、权重、状态和操作，避免横向滚动。
- 列表字段可配置 `itemType`（文本/数字/日期/链接/图片/视频/颜色/开关/下拉）；图片与视频元素当前按 URL 文本多值编辑，逐项选择附件留待后续。旧 `list_image` 加载后自动归一化为 `list + itemType=image`。
- 批量导入/导出、字段改名自动迁移、`object` 嵌套未实现。
- Halo 2.27 控制台本身没有暗色主题（组件包无 `.dark`/`prefers-color-scheme` 样式），因此页面只做浅色，与宿主一致。
- 类型与记录的删除保护在服务端强制执行；接口删除仍由 Console 前置检查（只影响配置，不丢数据）。
- MCP 工具已覆盖控制台的类型、分组、条目、接口 CRUD 与公开数据预览；附件选择器、拖拽排序等纯 UI 交互不通过 MCP 暴露。

## 目录

```text
build.gradle                 Halo 插件 + UI 构建
gradle.properties            插件版本号（version=1.0.2）
src/main/java/cn/litx/showdata/
  extension/                 ShowType / ShowGroup / ShowRecord / ShowEndpoint / FieldDef / GroupDef
  service/                   TypeService / GroupService / RecordService / EndpointService
                             RecordValidator / ReferenceService / ResponseAssembler
                             TypeWriteService / GroupWriteService / EndpointWriteService
                             （console 与 MCP 共用的写入校验）
  endpoint/                  公开 /showData/{path} 与控制台写入端点
  mcp/                       可选 MCP Tool Provider（依赖 MCP Server API）
  theme/                     首屏数据注入（TemplateHeadProcessor + payload 组装）
  util/                      FieldTypes / FieldValues / ListCodec / Sorts / Names
src/main/resources/
  plugin.yaml
  logo.svg
  extensions/role-templates.yaml
ui/                          Vue 3 + @halo-dev/components 控制台 UI
scripts/dev.sh               本地 Halo 开发环境启动脚本
docs/screenshots/            README 截图
prototype/                   需求评审阶段的 HTML 原型（不参与构建）
REQUIREMENTS.md / DESIGN.md  需求与设计文档
```