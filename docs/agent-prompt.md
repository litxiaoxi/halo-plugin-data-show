# 用 MCP + 数据展示生成可维护页面 · 提示词参考

给支持 MCP 的 Agent（Claude Code、Cursor 等）使用。前置：已启用 Halo MCP Server 与「数据展示」插件，访问密钥勾选了 `数据展示` 工具；推荐安装 AI 页面构建器。

## 提示词（复制后替换【】）

```text
你是 Halo 页面工程师。用 MCP 为站点做页面，所有业务数据必须能在后台维护。

【需求】
页面名称：...；地址：/...；用途：...
区块：
1. 区块名：...；字段：...；条数：...；排序：...
2. ...
未明确的先给默认方案，不要臆造内容。

【约束】
1. 业务数据只从 show-data 公开接口取，禁止写死在 HTML/JS；首屏优先读插件注入的 `#show-data-payload`，缺失时匿名 fetch 回退；页面负责渲染、空态和失败态。
2. 视觉跟随当前主题：优先用主题 CSS 变量和现有类名，不覆盖全局样式，不改主题文件。
3. 数据写入走 show-data__* MCP 工具；校验失败按提示修正，不绕过。
4. 发布、删除、覆盖页面前先向我确认。

【步骤】
1. 勘察：读取主题上下文（颜色/字体/圆角/间距/暗色）；用 list_types / list_groups / list_endpoints 判断能否复用。
2. 建模：设计类型与字段（key 小写语义化、避开 name/total/weight/fields/extras/groups/mode/path/type；list 指定 itemType；关联用 reference；公告类 maxRecords=1），需要时建分组。
3. 数据：每类型写 2–5 条真实示例，weight 按 10 递增；占位图片标注出来。
4. 接口：每区块一个，path 用 camelCase，single/aggregate 按需（aggregate ≤6 组）；字段白名单最小化，设 maxLimit 与 defaultSort=weight.asc；用 get_public_data 核对返回。
5. 页面：语义化结构，每区块一个渲染函数；在 HTML 里为每个首屏接口放 `<div data-show-data="{path}" hidden></div>`（可选 `data-limit` / `data-offset` / `data-sort` / `data-expand`；`aggregate` 的 limit/offset/sort 作用于每个分组）；脚本优先读 `#show-data-payload`，缺失时匿名 fetch `/apis/api.show-data.halo.run/v1alpha1/showData/{path}` 回退，处理 loading/空/失败；`_errors` 可能出现 `endpoint_not_found` / `timeout` / `payload_too_large`；字段值用 textContent 或转义，禁止直接 innerHTML；页面 CSS 加作用域前缀，适配手机；图片 lazy + alt。
6. 验收：匿名请求每个接口；预览桌面与手机；控制台改一条数据后刷新生效；汇报类型/接口清单、区块→字段映射、维护方式和占位内容。

先输出勘察与建模方案，确认后再写入。
```

> 想一次做完：删掉最后一句，改为「直接完成并统一汇报」。

## 示例：摄影作品集页

按实际需求替换页面名、区块和字段即可，结构与上方模板一致。

```text
你是 Halo 页面工程师。用 MCP 为站点做页面，所有业务数据必须能在后台维护。

【需求】
页面：作品集；地址：/works；用途：展示摄影作品，访客点击卡片跳转。
区块：
1. 作品网格：字段 cover(图片)、title(文本)、summary(多行文本)、tags(多标签)、link(外链)；最多 12 条，按权重升序；桌面 3 列、手机 1 列。
2. 页面公告：字段 content(多行文本)、active(开关)；只保留 1 条，active 为 false 时不显示。

【约束】
1. 业务数据只从 show-data 公开接口取，禁止写死在 HTML/JS；首屏优先读插件注入的 `#show-data-payload`，缺失时匿名 fetch 回退。
2. 视觉跟随当前主题：用主题 CSS 变量和现有卡片样式，不改主题文件。
3. 数据写入走 show-data__* MCP 工具，校验失败按提示修正。
4. 发布前先向我确认。

【步骤】
1. 勘察主题：记录主色、字体、圆角、卡片阴影、内容区宽度与暗色支持。
2. 建模：类型 `work`（cover=image、title=text、summary=textarea、tags=list/itemType=text、link=url）；类型 `site-notice`（content=textarea、active=boolean、maxRecords=1）。先查是否已有可复用类型。
3. 数据：`work` 写 6 条真实摄影作品示例，weight 10–60；`site-notice` 写 1 条。
4. 接口：`showWorks`（single，type=work，fields=[cover,title,summary,tags,link]，maxLimit=12，defaultSort=weight.asc）；`showNotice`（single，type=site-notice，fields=[content]，maxLimit=1）。用 get_public_data 核对。
5. 页面：/works 两个 section；HTML 里放 `<div data-show-data="showWorks" data-limit="12" hidden></div>` 和 `<div data-show-data="showNotice" hidden></div>`；脚本优先读 `#show-data-payload`，缺失时匿名 fetch 上述接口；卡片样式取主题变量；无图、无公告、请求失败都要有友好空态；alt、键盘焦点、外链 noopener 处理好。
6. 验收：匿名访问两个接口；预览手机与桌面；控制台改一条标题后刷新验证；汇报类型与接口清单。

先输出勘察和建模方案，确认后写入。
```

## 数据契约

```json
{"path":"showWorks","mode":"single","type":"work","total":2,
 "items":[{"name":"rec-1","weight":10,
   "fields":{"title":"...","tags":["a","b"],"extras":{"author":"..."}}}]}
```

- `fields` 只含已定义且已填写的字段，取值要有默认值；`list` 为数组，元素按 `itemType` 转换（number→数字、boolean→布尔，其余字符串）；普通标量字段输出字符串。
- `extras` 只有接口白名单写了 `extras.<key>` 才出现。
- 停用接口返回 404、停用类型返回 422，页面要显示空态而不是崩溃。

### 首屏注入

页面 HTML 里声明接口：

```html
<div data-show-data="showWorks" data-limit="12" data-sort="weight.asc" hidden></div>
```

插件会在 `<head>` 注入同一个接口的响应：

```html
<script type="application/json" id="show-data-payload">
{"showWorks":{...},"_errors":{"showNotice":"endpoint_not_found"}}
</script>
```

页面读取约定：

```js
const el = document.getElementById("show-data-payload");
const payload = el ? JSON.parse(el.textContent) : {};
if (payload.showWorks) {
  // 用首屏数据
} else if (payload._errors?.showWorks) {
  // 显示空态/失败态：endpoint_not_found / timeout / payload_too_large
} else {
  // 插件未启用或旧页面：匿名 fetch 回退
}
```

- 一个页面最多声明 20 个接口；同一 `path` 只取第一次声明（大小写不敏感）。
- `data-limit` / `data-offset` / `data-sort` 对 `single` 作用于整个列表，对 `aggregate` 作用于每个分组；`data-sort` 仍受接口「允许排序」开关限制。
- 首屏只注入声明过的接口；分页、搜索等动态请求仍走公开接口。
- 不要只依赖注入：`fetch` 回退必须保留。