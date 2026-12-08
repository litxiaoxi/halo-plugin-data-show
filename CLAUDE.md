# 项目上下文

## 基本信息

- 插件名：`show-data`（Halo 控制台显示「数据展示」）
- 包名：`cn.litx.showdata`
- 作者：Litx
- 站点：<https://litx.cn>（Halo 2.27.3 / halo-pro / Java 21）
- 仓库：<https://github.com/litxiaoxi/halo-plugin-data-show>
- **本地开发端口：8096（固定，不要切换）**
- 本地开发账号：`admin` / `admin123`
- 本地 MySQL：root / 123456（本项目 Dev 环境使用独立 H2，不依赖 MySQL）

## 构建与运行

```bash
./gradlew build          # Java + UI + 测试 + 产物 build/libs/show-data-1.0.2.jar
cd ui && pnpm build      # 只构建前端
bash scripts/dev.sh      # 启动本地 Halo（.tools/halo/halo.jar，H2，8096）
```

- `.tools/` 已 gitignore，包含本地 Halo jar 与 H2 数据，不要提交。
- Dev 模式从 `build/classes/java/main`、`build/resources/main` 加载插件；改 Java 代码后 `./gradlew classes` 并**重启 Halo**（停用/启用不会刷新插件类加载器，旧类会继续生效）。只改 UI 资源时可停用/启用插件。
- `plugin.yaml` 的 `requires` 为 `>=2.27.0`：UI bundler 需要能推导稳定的 Halo 目标以输出 ESM（`ui-plugin.json`）。

## 架构约束（实现时不要破坏）

- 4 个固定 Extension：`ShowType` / `ShowGroup` / `ShowRecord` / `ShowEndpoint`，外加嵌套 `FieldDef` / `GroupDef`。
- 索引 6 个：`ShowType.slug`（唯一）、`ShowGroup.displayName`（唯一）、`ShowRecord.typeSlug`、`ShowRecord.enabled`、`ShowRecord.weight`（null→100）、`ShowEndpoint.path`（唯一）。
- 公开接口只有一条物理路由：`GET /showData/{path}`。
- 首屏数据注入走 `TemplateHeadProcessor`（`theme/ShowDataHeadProcessor`），同时覆盖标准 SinglePage/文章和 AI 页面构建器的 ThemePage。AI 页面构建器的页面由 `PageRouter`/`PageRenderer` 渲染，不经过 `ReactiveSinglePageContentHandler`，不要用内容处理器做首屏注入。
- 页面用 `<div data-show-data="{path}" hidden></div>` 声明首屏接口；插件复用 `EndpointService` + `ResponseAssembler` 组装，注入 `<script type="application/json" id="show-data-payload">`；停用/失败写入 `_errors`；页面 JS 优先读注入结果，缺失时匿名 fetch 回退。只注入声明过的接口，最多 20 个、最多 4 个并发组装；单接口 5 秒、整页 5 秒预算，超时写入 `_errors.timeout`，不整页丢弃。属性名与 path 去重大小写不敏感。
- aggregate 接口的 marker `data-limit`/`data-offset` 映射到每个分组的 `groups.<key>.limit/offset`；`data-sort` 与公开接口一致受 `allowSort` 控制，分组可用 `groups.<key>.sort` 覆盖全局排序。
- payload 超过 1MB 时按响应体从大到小丢弃并写入 `_errors.payload_too_large`，不能因单个接口过大清空整页首屏数据。
- 公开输出只认当前 `ShowType.spec.fields` ∩ `data`；已删字段不输出；`list`/`list_image`/多选外键输出数组；列表元素按 `FieldDef.itemType` 输出（number→JSON 数字、boolean→布尔，其余字符串）；`extras` 仅白名单 `extras.<key>` 输出。
- 类型写/删走 `console.api.show-data.halo.run/v1alpha1/types`；记录写/删走 `.../records`；接口写/删走 `.../endpoints`；分组写/删走 `.../groups`；editor 对 `showtypes` / `showgroups` / `showrecords` / `showendpoints` 只有 `get/list`。接口路径大小写不敏感唯一等规则因此不会被标准 API 绕过。
- 类型字段 key 禁止保留字（`name/total/weight/fields/extras/groups/mode/path/type`），且类型内唯一；类型写入端点强制校验。
- 类型可配置 `spec.maxRecords`（null=不限，1–1000；1 表示站点配置单条）。超限只在**新建**记录时由 `RecordValidator` 拒绝（409 `record_limit_reached`），控制台与 MCP 共用；调低上限不删除已有记录，更新记录不受限。
- 类型已有记录时，已保存字段的 key 锁定；**新增但未保存的字段仍可自由命名**（`FieldEditor` 用 `_uid` 区分，提交前剥离）。服务端在 `TypeWriteService` 用「同一位置 + 相同 label 的新 key」识别改名并拒绝；单纯删除字段仍然允许。
- slug 是记录/接口/字段引用的关联键：无任何引用时可在「编辑类型」中修改；有引用时服务端返回 409。类型 metadata.name 不会随 slug 变化，新建类型时会自动避让重名。
- 试调器必须用**匿名 fetch**（`credentials: "omit"`）请求公开接口，才能发现权限配置问题；不要改回带管理员会话的 axios。响应区显示真实的 `Cache-Control`。
- MCP 接入使用 `run.halo.mcpserver:api` 的 `compileOnly` 依赖，**禁止**把 API 或 MCP SDK 打进插件 jar；Provider 通过 `@ConditionalOnClass(name = "run.halo.mcpserver.api.McpToolProvider")` 注册，MCP Server 未安装时插件必须能正常启动。
- MCP 工具名是插件内局部 `snake_case`，协议名由 MCP Server 生成（`show-data__list_records`）；不要自行拼接插件前缀。工具名在整个插件内唯一。
- MCP 条目写入复用 `RecordValidator`：`create_record` 把数字/布尔/数组规范化为 `Map<String,String>`；`update_record` 是合并语义，`null` 删除字段值，未知字段仍由 validator 拒绝。
- MCP 类型写入复用 `TypeWriteService`：字段 key 唯一/保留字、slug 唯一性、引用目标、删除保护与 slug 改名保护都不得在 MCP 侧另写一套；`update_type.fields` 是整组替换。
- MCP 分组写入复用 `GroupWriteService`：分组名唯一、重命名同步所属类型、仍有类型时拒绝删除；分组按 displayName（类型引用值）或 metadata.name 定位。
- MCP 工具 schema 中允许显式 `null` 的可选参数必须用 `anyOf: [{type}, {type: null}]`，不能用 `type: [..., "null"]`：MCP Server 的 networknt + Jackson 3 校验器对数组 type 会抛异常并拒绝该工具全部调用。
- MCP 接口写入复用 `EndpointWriteService`：路径大小写不敏感唯一、single/aggregate 结构、类型存在、返回字段属于类型、分组 key/limit、最多 6 组与 1–200 限幅都不得在 MCP 侧绕过；公开组装同样拒绝超过 6 组的历史配置。
- MCP 的 `get_public_data` 必须复用 `ResponseAssembler`，不能另写一套字段裁剪/排序逻辑；`delete_record` 必须复用 `ReferenceService` 的引用保护。
- Halo 会对 Extension 写入做 OpenAPI schema 校验：`data` 是 `Map<String,String>`，前端提交前必须把 number/boolean/list 转成字符串。
- 公开角色必须同时聚合到 `anonymous` 与 `authenticated`。

## 关键文件

- `src/main/java/cn/litx/showdata/ShowDataPlugin.java`：Scheme 与索引注册
- `service/ResponseAssembler.java`：single/aggregate、字段裁剪、list 数组化、extras、expand
- `service/RecordValidator.java`：空值合法、错值不合法、默认值写入、旧字段放行
- `service/ReferenceService.java`：引用校验、引用计数、删除保护
- `endpoint/ShowDataPublicEndpoint.java` / `ShowDataConsoleEndpoint.java` / `ShowDataTypeConsoleEndpoint.java`
- `mcp/ShowDataMcpToolProvider.java` / `mcp/ShowDataMcpConfiguration.java`：可选 MCP 工具
- `service/TypeWriteService.java` / `service/EndpointWriteService.java`：类型/接口写入校验（MCP 复用）
- `service/GroupWriteService.java` / `endpoint/ShowDataGroupConsoleEndpoint.java`：分组写入、重命名同步类型、删除保护
- `theme/ShowDataHeadProcessor.java` / `theme/ShowDataPayloadService.java` / `theme/PageContentResolver.java`：首屏数据注入（`TemplateHeadProcessor`，覆盖标准页与 AI 页面构建器页）
- `ui/src/composables/useShowDataGroups.ts`：分组缓存、排序与跨面板比较
- `ui/src/views/ShowDataView.vue` + `ui/src/components/*Panel.vue`
- `ui/src/api/index.ts`：手写 typed axios 层（`generateApiClient` 已配置，后续可替换）

## 已知取舍

- 动态表单使用 Halo 组件 + 原生控件（非 FormKit schema）；附件/列表/外键为自定义 Vue 控件。
- 列表字段用 `itemType` 指定元素类型（text/number/date/url/image/video/color/boolean/select）；旧 `list_image` 等价于 `list + itemType=image`，编辑器加载后自动归一化。图片/视频元素仍按 URL 文本多值编辑。
- 分组是独立 `ShowGroup`（`displayName` 唯一、`order` 默认 100、`description`）；`ShowType.spec.group` 保存分组显示名（≤40，空 = 未分组），仅用于控制台归类，不影响公开输出与记录校验。分组写/删走 console `.../groups`；重命名会同步改写所有已分配类型的 `spec.group`，删除时仍有类型引用会被拒绝。控制台按分组 `order` 排序展示（未管理分组名在其后，未分组置底），记录页类型选择器用 `optgroup` 同步分组。
- 删除字段后旧记录保留历史值：动态表单提交时会带上未在当前类型定义中的旧 key。
- 记录更新只校验发生变化的字段值（未变的值按写入时的定义保留），因此改 options/itemType 后旧记录仍可启用/停用/改权重。创建时只有「缺少 key」才写入默认值，显式空字符串表示用户主动清空默认值。
- 列表字段的 `listSeparator` 是存储格式的一部分：类型已有记录时服务端拒绝修改，控制台也会禁用输入。
- `expand` 的参数用一次 `metadata.name in (...)` 批量查询，不再逐条 fetch。
- Halo 2.27 控制台没有暗色主题，UI 只做浅色。
- 原型在 `prototype/`，是需求评审产物，不参与构建。