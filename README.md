# 数据展示（show-data）

Halo 2.27 插件：用「数据描述数据结构」的方式维护站点展示内容。类型、字段、条目与公开接口都在后台配置，**加字段不用改代码、不用重装插件**。

- 站点：<https://litx.cn>
- 作者：Litx
- 仓库：<https://github.com/litxiaoxi/halo-plugin-show-data>
- 本地开发端口：**8096**（固定）

## 功能

- **类型与字段**：后台新建类型，拖拽/上下移动字段，配置控件类型、列表元素类型、默认值、选项、列表分隔符、外键目标。
- **数据条目**：按类型维护条目；动态表单按字段定义实时生成；附件选择、标签多值、外键选择、权重与启用开关。
- **分组归类**：独立维护类型分组（名称、排序、说明），类型按分组在控制台归类展示；重命名分组会同步刷新所属类型。
- **条目上限**：类型可设置最多条目数（留空不限）；设为 1 即成为只保留一份的站点配置。调低上限不会删除已有条目，只阻止继续新建。
- **公开接口**：后台配置 `single` / `aggregate` 两种接口，前台通过一条固定路由访问：
  ```text
  GET /apis/api.show-data.halo.run/v1alpha1/showData/{path}
  ```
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

产物在 `build/libs/show-data-1.0.0.jar`，在 Halo 控制台「插件 → 安装」上传并启用。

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

## 公开接口示例

```bash
# single
curl 'http://localhost:8096/apis/api.show-data.halo.run/v1alpha1/showData/showVideos?limit=20&sort=weight.asc'

# aggregate，每组独立条数
curl 'http://localhost:8096/apis/api.show-data.halo.run/v1alpha1/showData/showCollection?groups.music.limit=5'

# 展开外键（1 层，最多 3 个字段）
curl 'http://localhost:8096/apis/api.show-data.halo.run/v1alpha1/showData/showNav?expand=group'
```

响应结构：

```json
{
  "path": "showVideos",
  "mode": "single",
  "type": "video",
  "total": 3,
  "items": [
    {
      "name": "rec-a1b2c3d4",
      "weight": 10,
      "fields": {
        "title": "杨泗港的橘色",
        "tags": ["江滩", "日落", "武汉"],
        "extras": { "device": "iPhone" }
      }
    }
  ]
}
```

- `list` / `list_image` / 多选外键输出数组；列表元素按 `itemType` 输出，`number` 为 JSON 数字、`boolean` 为布尔，其余为字符串（`list_image` 等价于图片元素）。
- 已删除字段的历史值不会输出。
- `extras` 只有白名单写 `extras.<key>` 才输出。
- 匿名与已登录用户都可读；停用的接口 404，停用的类型 422，停用的记录不返回。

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
gradle.properties            插件版本号（version=1.0.0）
src/main/java/cn/litx/showdata/
  extension/                 ShowType / ShowGroup / ShowRecord / ShowEndpoint / FieldDef / GroupDef
  service/                   TypeService / GroupService / RecordService / EndpointService
                             RecordValidator / ReferenceService / ResponseAssembler
                             TypeWriteService / GroupWriteService / EndpointWriteService
                             （console 与 MCP 共用的写入校验）
  endpoint/                  公开 /showData/{path} 与控制台写入端点
  mcp/                       可选 MCP Tool Provider（依赖 MCP Server API）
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