# 「数据展示」插件 · 系统设计

> 依据：`docs/REQUIREMENTS.md`（需求分析，16 章 / 42k 字符）
> 目标站点：https://litx.cn　Halo 2.27.3（halo-pro）　JVM 21　PostgreSQL 18.6
> 编写日期：2026-12-01

---

## 〇、设计总览

### 0.1 一句话架构

**三个永不改动的 Java 模型 + 一条通用路由 + 三个 Console 页面**，
用「数据描述数据结构」的方式，让类型、字段、接口都能在后台增删改查而不动代码。

```
┌─────────────────────────────────────────────────────┐
│ Console UI（Vue 3 + @halo-dev/components）           │
│  /show-data/types      类型与字段管理                 │
│  /show-data/records    数据条目管理（动态表单）        │
│  /show-data/endpoints  接口管理与试调                 │
└──────────────────────┬──────────────────────────────┘
                       │ 自动生成的 CRUD API + 自定义聚合 API
┌──────────────────────▼──────────────────────────────┐
│ Server（Spring WebFlux / Reactor）                   │
│  ShowDataPlugin（生命周期 + Scheme 注册）             │
│  ShowType/ShowRecord/ShowEndpoint（3 个 Extension）  │
│  ShowDataEndpoint（CustomEndpoint，单条通用路由）      │
│  RecordValidator / RecordWriter / EndpointResolver   │
│  ResponseAssembler（single / aggregate）              │
└──────────────────────┬──────────────────────────────┘
                       │ ReactiveExtensionClient
┌──────────────────────▼──────────────────────────────┐
│ Halo Extension Store（PostgreSQL）                   │
│  showtypes / showrecords / showendpoints             │
└─────────────────────────────────────────────────────┘
```

### 0.2 设计原则（与需求的 C1–C5 对应）

| 原则 | 落地方式 |
|---|---|
| 无硬编码业务字段 | 3 个模型的 spec 只含系统字段 |
| 一条数据只存一份 | `data` 唯一业务值容器，`extras` 独立命名空间 |
| 引用唯一 | 记录只挂 `typeSlug` |
| 接口可配置 | `ShowEndpoint` 支持 single / aggregate 两模式 |
| 层级真实 | 分组用独立类型表达，不用裸字段 |

---

## 一、工程结构

### 1.1 脚手架与命名

```bash
pnpm create halo-plugin
```

| 项 | 值 | 说明 |
|---|---|---|
| Plugin name | `show-data` | 只允许小写字母/数字/连字符 |
| Domain | `cn.litx` | 与本机其他项目统一 |
| 包名 | `cn.litx.showdata` | 脚手架自动生成 |
| Author | `Litx` | |
| Include UI | yes | |
| UI tool | vite | 与 Halo 2.26+ 默认一致 |

### 1.2 目录结构

```
show-data/
├── build.gradle / settings.gradle / gradle.properties
├── gradlew / gradlew.bat
├── gradle/wrapper/
├── scripts/dev.sh                        # 本地 Halo 启动 + 自动启用插件
├── src/main/
│   ├── java/cn/litx/showdata/
│   │   ├── ShowDataPlugin.java           # 生命周期 + 5 个索引注册
│   │   ├── extension/
│   │   │   ├── ShowType.java / ShowRecord.java / ShowEndpoint.java
│   │   │   └── FieldDef.java / GroupDef.java
│   │   ├── endpoint/
│   │   │   ├── ShowDataPublicEndpoint.java   # GET /showData/{path}
│   │   │   └── ShowDataConsoleEndpoint.java  # 记录写/删 + 校验
│   │   ├── service/
│   │   │   ├── TypeService.java / RecordService.java / EndpointService.java
│   │   │   ├── RecordValidator.java / ReferenceService.java
│   │   │   ├── ResponseAssembler.java / ApiException.java
│   │   └── util/
│   │       ├── ListCodec.java / Sorts.java / Names.java
│   └── resources/
│       ├── plugin.yaml
│       ├── logo.svg
│       ├── extensions/role-templates.yaml
│       └── ui/                           # 构建产物
└── ui/
    ├── src/
    │   ├── index.ts                      # definePlugin 入口（3 个路由，共用一个菜单项）
    │   ├── api/index.ts                   # 手写 typed axios 层（复用 axiosInstance）
    │   ├── views/ShowDataView.vue         # 页面头 + 顶部 Tabs
    │   ├── components/
    │   │   ├── TypesPanel.vue             # 类型列表 + 字段编辑器
    │   │   ├── FieldEditor.vue            # 字段增删改排序与配置
    │   │   ├── RecordsPanel.vue           # 数据条目表格 + 动态表单弹窗
    │   │   ├── DynamicForm.vue            # 按字段定义渲染控件
    │   │   ├── AttachmentInput.vue        # image / video 附件选择
    │   │   ├── ListInput.vue              # list / list_image 多值输入
    │   │   ├── ReferenceSelect.vue        # 外键单选 / 多选
    │   │   ├── EndpointsPanel.vue         # 接口列表 + 配置详情
    │   │   └── EndpointTester.vue         # 试调弹窗
    │   ├── composables/useShowDataTypes.ts
    │   ├── utils/clipboard.ts
    │   └── styles/console.css
    ├── package.json / vite.config.ts / tsconfig*.json
    └── build.gradle
```

### 1.3 plugin.yaml

```yaml
apiVersion: plugin.halo.run/v1alpha1
kind: Plugin
metadata:
  name: show-data
spec:
  version: 1.0.0                # SemVer（REQUIRED）；脚手架/Gradle 可用 ${version} 注入
  enabled: false
  requires: ">=2.27.0"          # UI bundler 需推导稳定目标以输出 ESM；同时使用 2.22+ 索引 API
  pluginDependencies:            # 可选依赖：MCP Server 不存在时插件仍可启动
    mcp-server?: ">=1.3.0 & <2.0.0"
  author:
    name: Litx
    website: https://litx.cn
  logo: logo.svg
  homepage: https://github.com/litxiaoxi/halo-plugin-show-data
  repo: https://github.com/litxiaoxi/halo-plugin-show-data
  issues: https://github.com/litxiaoxi/halo-plugin-show-data/issues
  displayName: 数据展示
  description: 用「数据描述数据结构」的方式维护站点展示内容：类型、字段、条目、公开接口都可后台配置，加字段不用改代码。
  license:
    - name: "GPL-3.0"
      url: "https://www.gnu.org/licenses/gpl-3.0.html"
```

> `requires` 取 `>=2.27.0`：后端只依赖 2.22 引入的 `IndexSpecs.single()` / `listBy` / `countBy`，
> 但 `@halo-dev/ui-plugin-bundler-kit` 需要从 `spec.requires` 推导出稳定的 Halo 目标版本才能输出 ESM
> （否则退回 IIFE 且不生成 `ui-plugin.json`）。当前站点是 2.27.3，取 2.27 下限是实际可用的最宽范围。

---

## 二、数据模型设计

### 2.1 ShowType（类型定义）

```java
@GVK(group = "show-data.halo.run", version = "v1alpha1",
     kind = "ShowType", plural = "showtypes", singular = "showtype")
public class ShowType extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowTypeSpec")
    public static class Spec {
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 32,
                pattern = "^[a-z][a-z0-9-]*$")
        private String slug;                 // 唯一，小写字母/数字/短横线

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 60)
        private String displayName;

        @Schema(maxLength = 200)
        private String description;

        /** null 视为启用；显式 false 时公开接口不再提供该类型的数据。 */
        private Boolean enabled;

        @ArraySchema(minItems = 0, maxItems = 200)
        private List<FieldDef> fields;       // ← 动态字段定义
    }
}
```

**FieldDef**（嵌套 POJO，不单独建模型）：

```java
@Data
@Schema(name = "ShowFieldDef")
public class FieldDef {
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 40,
            pattern = "^[a-z][a-zA-Z0-9_]*$")
    private String key;              // [a-z][a-zA-Z0-9_]*

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 60)
    private String label;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
            allowableValues = {"text", "textarea", "number", "date", "url", "image", "video",
                "select", "boolean", "color", "list", "list_image", "reference"})
    private String type;             // 控件类型；未知值后台降级为 text 并提示

    private String defaultValue;
    private List<String> options;    // select 用
    private String listSeparator;    // 默认 "|"
    private Integer maxItems;        // list 用，默认 20
    private String placeholder;
    private String help;
    private Integer order;

    // ── reference（外键）专用 ──
    private String refTypeSlug;      // 指向哪个 ShowType
    private Boolean multiple;        // true = 多选（存分隔的名称列表）
    private String refDisplayField;  // 展示时取目标记录的哪个字段（默认 title）
}
```

**关于列表/详情视图**（决策记录）：曾设计过 `showInList` 字段标记（借鉴 showcase 的 `showInCard`），
让一个接口按该标记区分「列表视图」与「详情视图」。

**已取消**。理由：

1. 本插件的展示数据量小（几十到几百条），**全字段返回的额外体积可忽略**——不像 showcase 有 13 条 × 12 字段的规模问题
2. 少一个概念就少一处出错可能：字段定义里不必再解释「这个开关到底影响什么」
3. 前端拿到全部字段后，想显示几个由自己决定，**比在数据层预先把视图切好更灵活**

**现行行为**：公开接口默认返回该类型的**全部当前字段**（按定义 ∩ 数据，未填的不出现）；
若 `ShowEndpoint.spec.fields` 显式配置了字段白名单，则只返回白名单内的字段（用于裁剪体积，不是分视图）。


### 2.2 ShowRecord（数据条目）

```java
@GVK(group = "show-data.halo.run", version = "v1alpha1",
     kind = "ShowRecord", plural = "showrecords", singular = "showrecord")
public class ShowRecord extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowRecordSpec")
    public static class Spec {
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private String typeSlug;

        @Schema(maxProperties = 200)
        private Map<String, String> data;   // 业务值，单一容器

        @Schema(maxProperties = 50)
        private Map<String, String> extras; // 独立命名空间

        private Integer weight;             // 默认 100（null 视为 100）
        private Boolean enabled;            // null 视为启用
    }
}
```

**关键约束（写入时强制）**：

| 约束 | 说明 |
|---|---|
| `data` 的 key 必须是所属类型已定义的字段 | 防止写入幽灵字段。**例外**：旧记录里由「已删除字段」留下的 key 允许原样保留（不校验、不输出），否则删字段后记录无法再编辑 |
| `extras` 的 key 不得与 `data` 的 key 重名 | 对应约束 C2 |
| `extras` 的 key 不得以 `_` 开头（保留给系统） | |
| 值统一为 String（数字/日期/布尔/list 都存字符串） | 新增字段不改存储结构；**前端提交前必须把 number/boolean/list 转成字符串，否则 Halo 的 schema 校验会 400** |

**`extras` 的公开输出**：只有某个 `ShowEndpoint` 在 `fields` 里显式写了 `extras.<key>` 才输出，响应形如 `"fields": { "extras": { "<key>": "<value>" } }`；默认不输出，避免内部备注泄漏。

### 2.3 ShowEndpoint（接口定义）

```java
@GVK(group = "show-data.halo.run", version = "v1alpha1",
     kind = "ShowEndpoint", plural = "showendpoints", singular = "showendpoint")
public class ShowEndpoint extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowEndpointSpec")
    public static class Spec {
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 40,
                pattern = "^[a-zA-Z][a-zA-Z0-9-]*$")
        private String path;              // showVideos，[a-zA-Z][a-zA-Z0-9-]*（保存时大小写不敏感唯一）

        @Schema(allowableValues = {"single", "aggregate"})
        private String mode;              // single（默认）| aggregate

        // single 模式
        private String typeSlug;
        private List<String> fields;

        // aggregate 模式
        private List<GroupDef> groups;

        // 共用
        private Boolean allowSort;        // null 视为 true（只允许 weight）
        private String defaultSort;       // "weight.asc"
        private Integer maxLimit;         // 默认 100，硬顶 200
        private Boolean enabled;          // null 视为启用；false 则接口 404
        private String description;
    }
}
```

**GroupDef**：

```java
@Data
@Schema(name = "ShowEndpointGroup")
public class GroupDef {
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 30,
            pattern = "^[a-z][a-zA-Z0-9]*$")
    private String key;               // 响应里的键名，[a-z][a-zA-Z0-9]*

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private String typeSlug;

    private List<String> fields;
    private Integer limit;            // 默认 100
    private String defaultSort;
}
```

### 2.4 模型命名规范

| 项 | 规则 | 理由 |
|---|---|---|
| `metadata.name` | `type-<slug>` / `rec-<8位随机>` / `ep-<path 全小写>` | 可读、可定位；metadata.name 必须符合 RFC1123（小写），故 path 的驼峰需转小写 |
| `slug` | `[a-z][a-z0-9-]*`，≤32；**创建后不建议修改** | 与 metadata.name 兼容；它是记录 `typeSlug` 的关联键，改前须确认无记录/引用 |
| 字段 `key` | `[a-z][a-zA-Z0-9_]*`，≤40 | 避免连字符带来的取值歧义 |
| 保留字 | `name` / `total` / `weight` / `fields` / `extras` / `groups` / `mode` / `path` / `type` | 与响应结构冲突 |

> 端点 `path` 保持大小写（`showVideos` 更好看），但 `metadata.name` 用 `ep-` + `path.toLowerCase()`。
> 因此保存时要求 `path` **大小写不敏感唯一**：`showVideos` 与 `showvideos` 会生成同一个 name，必须拒绝后者。

### 2.5 `enabled` 语义（统一约定）

| 字段 | `null` | `false` |
|---|---|---|
| `ShowType.spec.enabled` | 视为启用 | 公开接口不再提供该类型的数据（引用它的接口返回 404） |
| `ShowEndpoint.spec.enabled` | 视为启用 | 该接口返回 404 |
| `ShowRecord.spec.enabled` | 视为启用 | 公开接口不返回该条 |

> 记录的 `enabled` 过滤必须走索引（见 3.2），否则只能全量取回内存过滤，会破坏 `total` 与分页语义。

---

## 三、索引策略（已简化：不做字段过滤）

### 3.1 决策记录：去掉字段过滤

**曾设计**：用「单索引 + 复合键编码」（把 `data` 的每个 `key=value` 编码成 `key\u0001value` 存进一个 multi 索引）来支持 `?fields.place=江滩` 这类任意字段过滤。

**已取消**。理由（按权重）：

1. **零真实需求**。核查现有 4 个页面的筛选实现：

   | 页面 | 筛选方式 | 数据量 |
   |---|---|---|
   | `/me` 视频区（全部/江滩/现场） | `allSlides.filter()` **前端过滤** | 3 条 |
   | `/movie` 展示架 | 分类由接口给定列表 | 13 条 |
   | `/collection` | 同上 | 13 条 |
   | `/webnav` 导航 | 无字段筛选（只有前端搜索框） | 74 条 |

   **全部是「全量取回 + 前端过滤」**，没有一处需要服务端按字段查。

2. **成本不低**。索引编码是整套设计里最绕的一块：要建 multi 索引、要处理 list 分隔符与编码一致性、要处理「编码与查询不一致」的风险、还要为它写专门的单测。

3. **为不存在的场景付复杂度，是典型的过度设计**。

> **同时修正一处误判**：需求文档曾把 showcase「只有 limit/offset、无通用筛选」列为缺陷六。
> 这个批评站不住——showcase 只有 13 条数据，不做字段过滤是对的。
> 已同步修正需求文档相应段落。

### 3.2 v1 实际保留的查询能力

| 能力 | 支持 | 说明 |
|---|---|---|
| 按类型取 | ✅ | 记录按 `typeSlug` 索引，这是必须的 |
| 分页 `limit` / `offset` | ✅ | 固定字段，无需动态索引 |
| 排序 | ✅ | 公开只允许 `weight`（索引名 `spec.weight`）；内部追加 `metadata.creationTimestamp` 做稳定 tie-break |
| 按动态字段过滤 | ❌ | **前端全量取回后自行 filter** |
| 关键字模糊搜索 | ❌ | 同上 |

**索引只建 5 个，全部是固定字段**：

```java
schemeManager.register(ShowType.class, specs ->
    specs.add(IndexSpecs.<ShowType, String>single("spec.slug", String.class)
        .indexFunc(t -> t.getSpec().getSlug())
        .unique(true).nullable(false)));                    // slug 全局唯一

schemeManager.register(ShowRecord.class, specs -> {
    specs.add(IndexSpecs.<ShowRecord, String>single("spec.typeSlug", String.class)
        .indexFunc(r -> r.getSpec().getTypeSlug()));        // 按类型取记录
    specs.add(IndexSpecs.<ShowRecord, Boolean>single("spec.enabled", Boolean.class)
        .indexFunc(r -> !Boolean.FALSE.equals(r.getSpec().getEnabled()))); // null 视为启用
    specs.add(IndexSpecs.<ShowRecord, Integer>single("spec.weight", Integer.class)
        .indexFunc(r -> r.getSpec().getWeight() == null ? 100 : r.getSpec().getWeight())); // 排序，null 归 100
});

schemeManager.register(ShowEndpoint.class, specs ->
    specs.add(IndexSpecs.<ShowEndpoint, String>single("spec.path", String.class)
        .indexFunc(e -> e.getSpec().getPath())
        .unique(true).nullable(false)));                    // path 唯一
```

**没有 `spec.data` 索引，没有 `IndexCoder`。**
**`spec.enabled` 必须建索引**：公开接口用 `Queries.equal("spec.enabled", true)` 过滤，Halo 的 `fieldSelector` 只能查已索引字段，否则直接报错。

### 3.3 数据量增长的应对（若将来真的需要）

明确触发条件，避免以后拍脑袋加功能：

- [ ] 单一类型记录数超过 **500 条**，且某个页面确实需要「只取该字段等于某值的记录」
- [ ] 全量取回的响应体超过 **200 KB** 且影响加载

满足任一条，再考虑补过滤。届时需要：建索引（改 `register()`）、重建存量索引、扩接口参数。
**在展示类内容里，这个「将来」大概率不会到来。**

---

## 三·补、外键（真关联）

### 3.补.1 决策：支持真外键（用户已确认）

**问题**：原设计里「某条数据属于某个分类」只能靠一个普通 `text` 字段存分类名称。这带来四个问题：

| 问题 | 后果 |
|---|---|
| 存的是名称而非 ID | 分类改显示名 → 所有记录关联断掉 |
| 分类没有实体 | 分类不能带图标、描述、自身排序 |
| 无约束 | 可以写错别字（`江摊`），系统不拦 |
| 计数要前端算 | 筛选胶囊上「江滩 1」得全量取回后数 |

`/webnav` 就是活例：6 个分组**每个都要带 SVG 图标**，用普通字段根本表达不了。

**决策**：**采用真外键**。分类是独立的 `ShowType` 记录，数据记录通过 `reference` 字段引用它的 `metadata.name`。

**为什么用 `metadata.name` 当 id**：它是 Halo 的稳定标识，**创建后不可改**。
改分类的「显示名」只改 `data.title`，`metadata.name` 不变 —— **关联天然不会断**。
这与 showcase 的做法一致（实测它存的就是 `showcase-category-e700091e607f` 这类稳定 id）。

### 3.补.2 FieldDef 的 reference 类型

```java
// type = "reference" 时生效
private String refTypeSlug;      // 指向哪个 ShowType（如 "nav-group"）
private Boolean multiple;        // 默认 false；true 时可关联多条（存分隔列表）
private String refDisplayField;  // 展示时取目标记录哪个字段，默认 "title"
```

**存储形态**（`data` 里仍是字符串，不改变存储结构）：

```json
"data": {
  "title": "腾讯视频",
  "url": "https://v.qq.com",
  "group": "type-nav-group-common"        // ← 存目标记录的 metadata.name
}
```

多选（`multiple=true`）时分隔存放：

```json
"tags": "tag-music|tag-life"              // ← 分隔符同 listSeparator
```

### 3.补.3 外键能做什么、不能做什么

| 能力 | 支持 | 说明 |
|---|---|---|
| 分类带图标/描述/排序 | ✅ | 因为分类是独立记录，有完整 spec |
| 改分类显示名不断链 | ✅ | 关联存 `metadata.name`，改 `data.title` 不影响 |
| 删除被引用的分类被阻止 | ✅ | 删除前检查引用数（见 3.补.5） |
| 多选关联 | ✅ | `multiple=true`，存分隔列表 |
| 单条记录的引用完整性校验 | ✅ | 写入时校验 `refTypeSlug` 存在、被引记录存在 |
| **服务端按外键筛选** | ❌ | 与「不做字段过滤」一致，前端按 `group` 字段自己筛 |
| **返回时展开被引对象的完整数据** | ⚠️ | 默认只返回 id；需展开时用 `expand` 参数（见 3.补.4） |

**不做「级联删除」**：删除分类不会删除其下的数据记录，只阻止删除并提示被引用数。
**数据比分类重要，不能因为删一个分类就丢数据。**

### 3.补.4 返回时的展开（expand）

默认只返回外键的 id，前端拿到 id 后用一次分类请求做映射：

```json
"fields": { "title": "腾讯视频", "group": "type-nav-group-common" }
```

**可选展开**（避免前端多一次请求）：

```
GET /showData/showNav?expand=group
→ "fields": {
     "title": "腾讯视频",
     "group": {
       "name":   "type-nav-group-common",
       "fields": { "title": "常用导航", "icon": "/upload/x.svg", "order": "1" }
     }
   }
```

**设计要点**：

- `expand` 只允许展开**声明为 reference 的字段**；其他字段传了也忽略
- 展开的层级**只有 1 层**（不递归展开被引对象里的引用），防止无限递归与意外放大
- 展开后该字段从「字符串」变成「对象」，前端必须按 `expand` 是否传参来分支处理
- 一次请求最多展开 3 个字段，避免单响应过大
- **被引记录不存在或 `enabled=false` 时，该字段按 `null` 处理并记录告警日志**，不得把停用记录的内容吐给前台
- 展开对象只放 `name` 与目标类型**当前字段**，不输出目标记录的 `extras`（除非端点白名单显式声明）
- `multiple=true` 的引用展开后是**对象数组**；其中任一 id 失效时该位置为 `null`，不丢其他项

### 3.补.5 引用完整性

**写入时**（记录保存）：

- `refTypeSlug` 必须是存在的 `ShowType`
- 引用值必须是目标类型下**真实存在的记录 `metadata.name`**
- `multiple=true` 时逐项校验，任一项不存在则整体拒绝

**删除时**（分类/被引记录）：

```
删除 ShowRecord 前：
  统计有多少其他记录引用了它的 metadata.name
  > 0 → 409 {"error":"resource_in_use","refs":12}
  = 0 → 允许删除
```

> 删除保护在 `DELETE /apis/console.api.show-data.halo.run/v1alpha1/records/{n}` 内执行。
> 标准 API 的 `DELETE showrecords` 已不对 editor 开放（见 4.6），因此不存在绕过路径。

**计算引用数的方式**：遍历所有 `reference` 字段的定义 → 对每个指向该类型的字段，
用 `listAll` + 内存比对统计。**数据量小，不走索引**（与「不做字段过滤」的取舍一致）。

> 这条不能偷懒：如果允许删掉被引用的分类，数据记录里的 `group` 就成了悬空 id，
> 前端展开时会 404，页面出现空白项。**宁可不给删，也不要产生悬空引用。**

### 3.补.6 与「不做嵌套」的关系

外键**不是嵌套**。区别很明确：

| | 嵌套 object | 外键 reference |
|---|---|---|
| 数据存在哪 | 同一条记录内部 | 两条独立记录 |
| 改分类名 | 要改所有引用它的记录 | 只改分类自己 |
| 能否单独管理分类 | 不能 | 能（独立类型、独立列表） |
| 存储 | 递归结构 | 一个字符串 id |

**这恰好是「二·补」结论的正确延伸**：不做嵌套（避免树形复杂度），但**允许用外键表达一对多关系**。
复杂度可控——只多一个字段类型、一层校验、一个展开参数。

### 3.补.7 工作量

| 项 | 复杂度 |
|---|---|
| `FieldDef` 加 3 个属性、新增 `reference` 类型 | 低 |
| 写入校验（refTypeSlug 存在 + 被引记录存在） | 中 |
| 删除保护（统计引用数） | 中 |
| `expand` 展开（1 层、最多 3 字段） | 中 |
| Console：`ReferenceSelect.vue` 外键选择控件 | 中 |
| Console：「被引用数」列（懒加载） | 低 |

**分类在哪管理**：**不新增页面**（已确认方案 B，见 5.5）。
分类就是一种 `ShowType`，在「数据条目」页把类型下拉切过去即可管理。
**Console 仍是 3 个页面**，只多了「被引用数」这一列与一个外键选择控件。

---

## 四、服务端设计

### 4.1 插件生命周期

```java
@Component
public class ShowDataPlugin extends BasePlugin {

    private final SchemeManager schemeManager;

    public ShowDataPlugin(PluginContext ctx, SchemeManager schemeManager) {
        super(ctx);
        this.schemeManager = schemeManager;
    }

    @Override
    public void start() {
        schemeManager.register(ShowType.class, specs ->
            specs.add(IndexSpecs.<ShowType, String>single("spec.slug", String.class)
                .indexFunc(t -> t.getSpec().getSlug())
                .unique(true).nullable(false))
        );

        schemeManager.register(ShowRecord.class, specs -> {
            specs.add(IndexSpecs.<ShowRecord, String>single("spec.typeSlug", String.class)
                .indexFunc(r -> r.getSpec().getTypeSlug()));
            specs.add(IndexSpecs.<ShowRecord, Boolean>single("spec.enabled", Boolean.class)
                .indexFunc(r -> !Boolean.FALSE.equals(r.getSpec().getEnabled())));
            specs.add(IndexSpecs.<ShowRecord, Integer>single("spec.weight", Integer.class)
                .indexFunc(r -> r.getSpec().getWeight() == null ? 100 : r.getSpec().getWeight()));
        });

        schemeManager.register(ShowEndpoint.class, specs ->
            specs.add(IndexSpecs.<ShowEndpoint, String>single("spec.path", String.class)
                .indexFunc(e -> e.getSpec().getPath())
                .unique(true).nullable(false))
        );
    }

    @Override
    public void stop() {
        schemeManager.unregister(Scheme.buildFromType(ShowEndpoint.class));
        schemeManager.unregister(Scheme.buildFromType(ShowRecord.class));
        schemeManager.unregister(Scheme.buildFromType(ShowType.class));
    }
}
```

**只建 5 个索引，全部是固定字段**：`ShowType.slug`、`ShowRecord.typeSlug`、`ShowRecord.enabled`、`ShowRecord.weight`、`ShowEndpoint.path`。
**没有 `spec.data` 索引** —— 因为不做字段过滤（见第三章）。

### 4.2 公开接口（单条通用路由）

```java
@Component
@RequiredArgsConstructor
public class ShowDataPublicEndpoint implements CustomEndpoint {

    private final EndpointService endpointService;
    private final ResponseAssembler assembler;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return SpringdocRouteBuilder.route()
            .GET("/showData/{path}", this::serve,
                builder -> builder.operationId("showData")
                    .description("按接口名返回展示数据")
                    .tag("ShowData Public"))
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("api.show-data.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> serve(ServerRequest request) {
        var path = request.pathVariable("path");
        return endpointService.resolve(path)          // 查 ShowEndpoint；不存在/未启用 → 404
            .flatMap(def -> assembler.assemble(def, request.exchange().getRequest().getQueryParams()))
            .flatMap(body -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                // 不缓存：保证后台改完刷新即生效（验收要求），同时允许 conditional request
                .header("Cache-Control", "public, max-age=0, must-revalidate")
                .bodyValue(body))
            .onErrorResume(TypeNotFoundException.class, e -> ServerResponse.unprocessableEntity()
                .bodyValue(Map.of("error", "type_not_found", "typeSlug", e.getTypeSlug())))
            .switchIfEmpty(ServerResponse.notFound().build());
    }
}
```

**最终 URL**：
```
GET /apis/api.show-data.halo.run/v1alpha1/showData/showVideos
```

> `TypeNotFoundException` 是插件内异常：`TypeService.find` 在类型不存在或 `enabled=false` 时抛出，
> 由 4.2 的 `onErrorResume` 统一转成 422。**不要让它和「接口不存在」的 404 混在一起。**

### 4.3 管理端接口（写入校验）

自动生成的 CRUD API 不做业务校验，因此 Console 的**类型与记录的写/删**走自定义端点：

```
POST   /apis/console.api.show-data.halo.run/v1alpha1/types        新建类型（字段 key 校验）
PUT    /apis/console.api.show-data.halo.run/v1alpha1/types/{n}    更新类型（含 slug 变更保护）
DELETE /apis/console.api.show-data.halo.run/v1alpha1/types/{n}    删除类型（引用保护）
POST   /apis/console.api.show-data.halo.run/v1alpha1/records      新建记录（含校验）
PUT    /apis/console.api.show-data.halo.run/v1alpha1/records/{n}  更新记录（含校验）
DELETE /apis/console.api.show-data.halo.run/v1alpha1/records/{n}  删除记录（含引用保护）
```

**为什么要这层**：需求「三」定了 key 合法性、`extras` 命名空间、list 分隔符冲突、引用完整性、删除保护等规则，
自动 CRUD API 完全不校验。**用自定义端点承载校验写/删，`showtypes` / `showrecords` 标准 API 只给读。**
`showendpoints` 的配置仍走标准 CRUD（Halo schema 校验结构，分组 key 唯一性在公开接口读取时二次校验）。
Role 模板里 editor 对 `showtypes` / `showrecords` 只保留 `get/list`，否则直接调标准 API 就能绕过全部校验。

**类型端点额外校验**：

| 校验 | 失败处理 |
|---|---|
| 字段 `key` 合法、非保留字、类型内唯一 | 400 + 指出 key |
| `reference` 字段的 `refTypeSlug` 存在（自引用除外） | 400 |
| `slug` 与已有类型重复 | 409 |
| 修改 `slug` 时旧 slug 仍被记录/接口/字段引用 | 409 + 引用计数 |
| 删除类型时仍有记录/接口/字段引用 | 409 + 引用计数 |

校验内容（对应需求 3.3「空值合法，错值不合法」）：

| 校验 | 失败处理 |
|---|---|
| `data` 的 key 都在类型定义里 | 400 + 指出非法 key；**旧记录里已删除字段留下的 key 放行** |
| `extras` 与 `data` 无重名 | 400 |
| `number` 字段可转为数字 | 400 + 字段定位 |
| `date` 字段可解析 | 400 |
| `select` 值在 options 内 | 400 |
| list 值内不含分隔符（若会冲突） | 400 + 提示改分隔符 |
| `typeSlug` 存在且启用 | 400 |
| 同一 `ShowType` 内字段 `key` 唯一 | 400 + 指出重复 key |
| number/boolean/list 值已转成 String | 400 + 提示前端做类型转换（Halo schema 会二次校验） |
| single 模式必须有 `typeSlug`；aggregate 必须有 `groups` | 400 |

### 4.4 响应组装（single / aggregate）

```java
@Component
@RequiredArgsConstructor
public class ResponseAssembler {

    private final RecordService recordService;
    private final TypeService typeService;
    private final ReactiveExtensionClient client;   // listPage 直接用 countBy + listAll

    Mono<Map<String, Object>> assemble(ShowEndpoint ep, MultiValueMap<String, String> params) {
        return "aggregate".equals(ep.getSpec().getMode())
            ? assembleAggregate(ep, params)
            : assembleSingle(ep, params);
    }

    private Mono<Map<String, Object>> assembleSingle(ShowEndpoint ep, MultiValueMap<String,String> params) {
        var typeSlug = ep.getSpec().getTypeSlug();
        return typeService.find(typeSlug)          // 不存在或已停用 → TypeNotFoundException（422）
            .switchIfEmpty(Mono.error(new TypeNotFoundException(typeSlug)))
            .flatMap(type -> {
                var limit = clampLimit(params.getFirst("limit"), ep.getSpec().getMaxLimit());
                var offset = Math.max(parseInt(params.getFirst("offset"), 0), 0);
                // allowSort 缺省视为 true（只允许 weight）；false 时忽略请求里的 sort，退回 defaultSort
                var sort = toSort(params.getFirst("sort"),
                    !Boolean.FALSE.equals(ep.getSpec().getAllowSort()),
                    ep.getSpec().getDefaultSort());
                return listPage(type, new ParsedPage(limit, offset, sort))
                    .map(page -> Map.of(
                        "path", ep.getSpec().getPath(),
                        "mode", "single",
                        "type", typeSlug,
                        "total", page.total(),
                        "items", page.items().stream()
                            .map(r -> flatten(r, type, ep.getSpec().getFields())).toList()
                    ));
            });
    }

    private Mono<Map<String, Object>> assembleAggregate(ShowEndpoint ep, MultiValueMap<String,String> params) {
        var groups = ep.getSpec().getGroups();
        return Flux.fromIterable(groups)
            .concatMap(g -> assembleGroup(g, params)   // 顺序查各组（concatMap，避免连接被打爆）
                .map(res -> Map.entry(g.getKey(), res)))
            .collectMap(Map.Entry::getKey, Map.Entry::getValue)
            .map(m -> Map.of(
                "path", ep.getSpec().getPath(),
                "mode", "aggregate",
                "groups", m                         // 空组也在 map 里，total=0
            ));
    }

    /**
     * 记录 → 响应元素：{name, weight, fields{...}}
     *
     * @param type      该记录所属类型（提供字段定义与 list 分隔符）
     * @param whitelist ShowEndpoint.spec.fields / GroupDef.fields；为空表示返回全部当前字段
     */
    private Map<String, Object> flatten(ShowRecord r, ShowType type, List<String> whitelist) {
        var data = r.getSpec().getData() == null ? Map.<String, String>of() : r.getSpec().getData();
        var defs = type.getSpec().getFields() == null ? List.<FieldDef>of() : type.getSpec().getFields();
        var whitelistSet = whitelist == null || whitelist.isEmpty() ? null : Set.copyOf(whitelist);

        var fields = new LinkedHashMap<String, Object>();
        for (FieldDef def : defs) {
            // 只遍历当前字段定义：已删除字段的历史 key 不会出现在响应里
            if (whitelistSet != null && !whitelistSet.contains(def.getKey())) {
                continue;
            }
            var raw = data.get(def.getKey());
            if (raw == null) {
                continue;                          // 允许缺字段，前端自行容错
            }
            fields.put(def.getKey(), convertValue(def, raw));
        }

        // extras.<key> 白名单：显式声明才输出
        if (whitelistSet != null && whitelistSet.stream().anyMatch(k -> k.startsWith("extras."))) {
            var extras = r.getSpec().getExtras() == null ? Map.<String, String>of() : r.getSpec().getExtras();
            var picked = new LinkedHashMap<String, String>();
            whitelistSet.stream()
                .filter(k -> k.startsWith("extras."))
                .map(k -> k.substring("extras.".length()))
                .forEach(k -> { if (extras.containsKey(k)) picked.put(k, extras.get(k)); });
            if (!picked.isEmpty()) {
                fields.put("extras", picked);
            }
        }

        var result = new LinkedHashMap<String, Object>();
        result.put("name", r.getMetadata().getName());
        result.put("weight", r.getSpec().getWeight() == null ? 100 : r.getSpec().getWeight());
        result.put("fields", fields);
        return result;
    }

    private Object convertValue(FieldDef def, String raw) {
        var sep = def.getListSeparator() == null ? "|" : def.getListSeparator();
        return switch (def.getType()) {
            case "list", "list_image" -> ListCodec.decode(raw, sep);
            case "reference" -> Boolean.TRUE.equals(def.getMultiple())
                ? ListCodec.decode(raw, sep)       // 多选外键输出数组
                : raw;
            default -> raw;                        // number/date/boolean 保持字符串，前端按需解析
        };
    }
}
```

### 4.5 参数解析与 Halo 查询映射（关键实现点）

参数形态：

```
single    : limit=<n>&offset=<n>&sort=weight.asc|weight.desc
aggregate : groups.<groupKey>.limit=<n>&groups.<groupKey>.offset=<n>
```

已取消 `fields.<key>=<value>`（见第三章）。

**三个必须写死的映射**（否则会 500 或分页错位）：

| 对外参数 | Halo 侧 | 说明 |
|---|---|---|
| `sort=weight.asc\|weight.desc` | `Sort.by("spec.weight").ascending()/descending()` | Halo 的排序属性**必须等于索引名**；对外用 `weight`，内部映射成 `spec.weight` |
| 未传 `sort` | `Sort.by("spec.weight").ascending().and(Sort.by("metadata.creationTimestamp").ascending())` | 加 creationTimestamp 做稳定 tie-break |
| `offset` | Halo 的 `PageRequest` 只有 page/size（1-based），**没有 offset** | 用 `listAll(options, sort).skip(offset).take(limit)`；`total` 用 `countBy(options)` 单独取 |
| `allowSort=false` | — | 忽略请求里的 `sort`，退回 `defaultSort`；`allowSort` 缺省视为 true |

```java
record ParsedPage(int limit, int offset, Sort sort) {}

Sort toSort(String sortParam, boolean allowSort, String defaultSort) {
    // 公开只允许 weight；对外 weight → 索引名 spec.weight
    var effective = allowSort && sortParam != null ? sortParam : defaultSort;
    var primary = "weight.desc".equals(effective)
        ? Sort.by(Sort.Order.desc("spec.weight"))
        : Sort.by(Sort.Order.asc("spec.weight"));
    return primary.and(Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
}

Mono<Paged> listPage(ShowType type, ParsedPage page) {
    var options = ListOptions.builder()
        .fieldQuery(Queries.and(
            Queries.equal("spec.typeSlug", type.getSpec().getSlug()),
            Queries.equal("spec.enabled", true)))
        .build();
    var total = client.countBy(ShowRecord.class, options);
    var items = client.listAll(ShowRecord.class, options, page.sort())
        .skip(page.offset())
        .take(page.limit())
        .collectList();
    return Mono.zip(total, items, Paged::new);
}
```

> 数据量小（触发条件 500 条），`listAll + skip` 的 O(n) 可接受；超过触发条件再改为 page 对齐的 `listBy`。
> `enabled` 必须建索引，否则 `Queries.equal("spec.enabled", true)` 会因找不到索引报错（见 3.2）。

**aggregate 的参数解析**：先按 `groups.<key>.` 前缀分流，每组的 `limit/offset` 独立；未知 key、畸形参数（`groups..limit`、`groups.movies.`）一律忽略，不报错（对应验收「不返回 500」）。
`assembleGroup` 与 single 一致：先查 `ShowType`，再用本组的 `limit/offset/sort/fields` 调 `listPage`，最后用 `flatten(record, type, group.fields)` 组装。

### 4.6 权限模板

```yaml
# src/main/resources/extensions/role-template-show-data.yaml
apiVersion: v1alpha1
kind: Role
metadata:
  name: show-data-role-anonymous-read
  labels:
    halo.run/role-template: "true"
    halo.run/hidden: "true"
    rbac.authorization.halo.run/aggregate-to-anonymous: "true"
rules:
  - apiGroups: ["api.show-data.halo.run"]
    resources: ["showData"]
    verbs: ["get"]
---
apiVersion: v1alpha1
kind: Role
metadata:
  name: show-data-role-manage
  labels:
    halo.run/role-template: "true"
    rbac.authorization.halo.run/aggregate-to-editor: "true"
  annotations:
    rbac.authorization.halo.run/module: "数据展示"
    rbac.authorization.halo.run/display-name: "数据展示管理"
    rbac.authorization.halo.run/ui-permissions: |
      ["plugin:show-data:manage"]
rules:
  # 接口配置：editor 可全量管理（Halo schema 校验结构）
  - apiGroups: ["show-data.halo.run"]
    resources: ["showendpoints"]
    verbs: ["get", "list", "create", "update", "delete", "patch"]
  # 类型：标准 API 只读，写/删走 console 端点
  - apiGroups: ["show-data.halo.run"]
    resources: ["showtypes"]
    verbs: ["get", "list"]
  - apiGroups: ["console.api.show-data.halo.run"]
    resources: ["types"]
    verbs: ["create", "update", "delete"]
  # 记录：只给读；写/删必须走 console 端点以触发校验与删除保护
  - apiGroups: ["show-data.halo.run"]
    resources: ["showrecords"]
    verbs: ["get", "list"]
  - apiGroups: ["console.api.show-data.halo.run"]
    resources: ["records"]
    verbs: ["create", "update", "delete"]
```

**安全边界（必须守住）**：

- 匿名**只给** `api.show-data.halo.run/showData` 的 `get`
- 匿名**绝不给** `show-data.halo.run` 下任何资源的 `list`
- 管理端权限只聚合到 `editor`（不聚合到 `authenticated`，避免普通注册用户可改数据）
- editor 对 `showrecords` **只有 `get/list`**：标准 API 的 `POST/PUT/DELETE showrecords` 一律 403，写/删只能走 console 端点，否则校验和删除保护可被绕过

### 4.7 MCP 工具接入（可选）

通过 Halo MCP Server 的 Provider API 暴露工具，不复制业务逻辑：

```groovy
compileOnly 'run.halo.mcpserver:api:1.3.0' // 不打进插件 jar
```

`plugin.yaml` 声明可选依赖 `mcp-server?: ">=1.3.0 & <2.0.0"`；`ShowDataMcpConfiguration` 用
`@ConditionalOnClass(name = "run.halo.mcpserver.api.McpToolProvider")` 注册 Provider，MCP Server 不存在时插件照常启动。

| 工具 | 复用逻辑 |
| --- | --- |
| `list_types` / `get_type` | `TypeService` + `RecordService.countByType` + `ReferenceService` 引用计数 |
| `create_type` / `update_type` / `delete_type` | `TypeWriteService`：字段 key、字段配置（`maxItems` / 默认值 / select 选项）、slug 唯一性、引用目标、删除保护、slug 改名保护、有记录时的 key 锁 |
| `list_groups` / `get_group` | `GroupService` + `TypeService`：分组排序与所属类型计数 |
| `create_group` / `update_group` / `delete_group` | `GroupWriteService`：分组名唯一、重命名同步改写所属类型、仍有类型时拒绝删除 |
| `list_records` / `get_record` | `RecordService`；关键字在内存过滤（设计上限 500 条） |
| `create_record` / `update_record` / `delete_record` | `RecordValidator` / `ReferenceService`；update 为合并语义，`null` 删除值 |
| `list_endpoints` / `get_endpoint` | `EndpointService.listAll` / `findAny`（含停用） |
| `create_endpoint` / `update_endpoint` / `delete_endpoint` | `EndpointWriteService`：路径大小写不敏感唯一、类型/字段白名单、分组结构（最多 6 组）、1–200 限幅 |
| `get_public_data` | `ResponseAssembler`，与公开接口输出完全一致 |

- 工具名是插件内局部 `snake_case`，MCP Server 生成协议名（`show-data__list_records`）。
- 所有工具要求已认证的 MCP 访问密钥；工具白名单在 Provider 回调前检查，是主要授权边界。
- 类型写入：`create_type` 自动生成并避让 metadata.name；`update_type.fields` 整组替换；`newSlug` 走与 console 相同的引用检查。
- 接口写入：单接口返回字段必须属于目标类型（`extras.<key>` 例外）；aggregate 分组 key 唯一、非保留字且最多 6 组；路径改名前不检查引用（路径不是关联键），但大小写不敏感唯一。
- 条目写入统一转成 `Map<String,String>`，数组按字段的 `listSeparator` 拼接；未知字段仍由 validator 拒绝。
- 分组按 displayName（类型引用的值）或 metadata.name 定位；`list_groups` 按 `spec.order`（null 视为 100）+ 中文名排序，与 console 一致。
- 允许显式 `null` 的可选参数用 `anyOf: [{type}, {type: null}]` 声明，**不能**用 `type: [..., "null"]`：MCP Server 的 networknt + Jackson 3 校验器遇到数组 type 会抛异常并拒绝该工具的所有调用。
- 分类统一为「数据展示」，MCP 管理页按插件 → 分类展示。
- 新增工具必须复用上述服务，避免出现与公开接口/console 端点不一致的第二套校验。

---

## 五、前端设计

### 5.1 入口文件

```ts
// ui/src/index.ts
import { IconDataBase } from "@halo-dev/components";
import { definePlugin } from "@halo-dev/ui-shared";
import { markRaw } from "vue";

export default definePlugin({
  components: {},
  routes: [
    {
      parentName: "Root",
      route: {
        path: "/show-data/types",
        name: "ShowDataType",
        component: () => import("./views/TypeListView.vue"),
        meta: {
          title: "类型与字段",
          searchable: true,
          permissions: ["plugin:show-data:manage"],
          menu: {
            name: "数据展示",
            group: "content",
            icon: markRaw(IconDataBase),
            priority: 30,
          },
        },
      },
    },
    {
      parentName: "Root",
      route: {
        path: "/show-data/records",
        name: "ShowDataRecord",
        component: () => import("./views/RecordListView.vue"),
        meta: { title: "数据条目", permissions: ["plugin:show-data:manage"] },
      },
    },
    {
      parentName: "Root",
      route: {
        path: "/show-data/endpoints",
        name: "ShowDataEndpoint",
        component: () => import("./views/EndpointListView.vue"),
        meta: { title: "接口", permissions: ["plugin:show-data:manage"] },
      },
    },
  ],
  ucRoutes: [],
  extensionPoints: {},
});
```

> 三个页面共用一个菜单项，页面内部用 Tabs 切换——**避免左侧菜单出现三个同级项，挤占其他插件位置**。

### 5.2 字段定义 → FormKit Schema 的映射（核心逻辑）

这是动态表单的关键：

```ts
// ui/src/utils/schema.ts
export function fieldToFormKit(f: ShowFieldDef): Record<string, unknown> {
  const common = {
    $el: f.type === "textarea" ? "textarea" : undefined,
    label: f.label,
    help: f.help,
    placeholder: f.placeholder,
    name: f.key,
    validation: f.type === "number" ? "number" : undefined,
  };

  switch (f.type) {
    case "text":
    case "textarea":
    case "url":
    case "color":
      return { ...common, $formkit: f.type === "textarea" ? "textarea" : "text" };
    case "number":
      return { ...common, $formkit: "number" };
    case "date":
      return { ...common, $formkit: "date" };
    case "boolean":
      return { ...common, $formkit: "toggle" };
    case "select":
      return {
        ...common,
        $formkit: "select",
        options: (f.options ?? []).map((o) => ({ label: o, value: o })),
      };
    case "image":
    case "video":
      return { $formkit: "attachment", name: f.key, label: f.label, accept: f.type === "image" ? "image/*" : "video/*" };
    case "list":
    case "list_image":
      return { $formkit: "listField", name: f.key, label: f.label, separator: f.listSeparator ?? "|", maxItems: f.maxItems ?? 20 };
    case "reference":
      // 外键：下拉列出目标类型的全部记录，展示 refDisplayField，存 metadata.name
      return {
        $formkit: "referenceSelect",
        name: f.key,
        label: f.label,
        refTypeSlug: f.refTypeSlug,
        multiple: !!f.multiple,
        displayField: f.refDisplayField ?? "title",
        help: f.help ?? `引用「${f.refTypeSlug}」`,
      };
    default:
      return { ...common, $formkit: "text" };
  }
}
```

`listField`、`attachment`、`referenceSelect` 是**自定义 FormKit 输入**，在 `index.ts` 的 `formkit.inputs` 注册。
对应组件：`ListField.vue`、`AttachmentInput.vue`、`ReferenceSelect.vue`。

**写入前的类型归一化（必须做，否则 Halo schema 校验 400）**：

| 字段类型 | 提交前处理 |
|---|---|
| `number` | `String(value)` |
| `boolean` | `"true"` / `"false"`（不要提交 Boolean） |
| `list` / `list_image` | 用 `listSeparator` join 成字符串 |
| `reference`（multiple） | 用 `listSeparator` join 成 `metadata.name` 列表 |
| 空值 | 统一为 `""`，**不要提交 `null`** |

> `ShowRecord.spec.data` 是 `Map<String,String>`，Halo 会对写入做 OpenAPI schema 校验；FormKit 的 `number`/`toggle` 产出的是 Number/Boolean，必须在 `DynamicForm` 提交前转换。

**`referenceSelect` 的行为约定**：

| 项 | 约定 |
|---|---|
| 选项来源 | `GET /apis/show-data.halo.run/v1alpha1/showrecords?fieldSelector=spec.typeSlug=<refTypeSlug>` |
| 显示文本 | 取目标记录 `data[refDisplayField]`（默认 `title`），为空则显示 `metadata.name` |
| 存储值 | 目标记录的 `metadata.name` |
| `multiple=true` | 多选，存分隔列表；分隔符与 `listSeparator` 一致 |
| 目标无记录 | 显示「目标类型下暂无记录」，并给出跳转去新建的链接 |
| 引用失效 | 保存时后端拒绝；加载已有数据时若 id 找不到，标红并提示「引用已失效」 |


### 5.3 组件职责

| 组件 | 职责 | 关键点 |
|---|---|---|
| `FieldEditor.vue` | 字段列表拖拽排序、行内编辑、新增删除 | 改 key 时若该类型已有记录则禁用并提示 |
| `DynamicForm.vue` | 用 `fields → FormKit schema` 渲染表单 | 新建时把 `defaultValue` 写进值（不是只显示） |
| `FieldInput.vue` | 单字段控件分发 | 与 `schema.ts` 保持一致的 switch |
| `AttachmentInput.vue` | image/video 附件选择 | 选中后回填 permalink；允许手填外链 |
| `ListField.vue` | list / list_image 编辑器 | 增删项；提交前 join 成字符串 |
| `ReferenceSelect.vue` | 外键选择 | 存目标记录 `metadata.name`；多选用分隔符 |
| `EndpointTester.vue` | 试调弹窗 | 直接请求并显示 JSON，便于发现配置错误 |
| `TypeListView.vue` | 左类型列表 + 右字段编辑器 | 显示「该类型有 N 条数据」「M 个接口引用」 |
| `RecordListView.vue` | 类型下拉 + 记录表 + 动态表单弹窗 | 空字段显示灰色「—」；有外键来源的类型显示「被引用数」列（见 5.5） |
| `EndpointListView.vue` | 接口列表 + 两步式新建 + 试调 | single / aggregate 分支 |

### 5.4 API 客户端

```ts
// ui/src/api/index.ts
import { axiosInstance } from "@halo-dev/api-client";
import { ShowDataV1alpha1Api } from "./generated";   // 由 generateApiClient 产出

export const showDataApi = new ShowDataV1alpha1Api(undefined, "", axiosInstance);
```

**不手写资源类型，不新建 axios 实例**（遵循 skill 的 API 请求规范）。

**读**走生成的标准 CRUD 方法；**类型与记录的增删改**分别走 `console.api.show-data.halo.run/v1alpha1/types` / `records`（自定义端点，会返回校验错误）。标准 API 的 `POST/PUT/DELETE showtypes` / `showrecords` 不对 editor 开放（见 4.6）。

### 5.5 页面原型结论：分类不单独成页**（决策记录）

外键让「分类」成为独立类型后，会出现一个界面问题：分类在哪管理？

**曾考虑**开第四个页面「分类管理」，列表显示图标、引用数、排序，删除时明确提示被引用条数。

**已决定不做独立页面**（用户选择方案 B）：

> **分类也是数据。** 它就是一种 `ShowType`，本来就该在「数据条目」页里管理。

**做法**：在 `RecordListView` 里：

1. 顶部类型下拉本来就包含全部分类类型，切过去即可管理分类记录
2. 列表**按当前类型的身份自动增加一列「被引用数」**——仅当该类型被某个 `reference` 字段指向时才显示
3. 删除某条分类记录时，若有引用则直接给出条数与跳转链接，无需另建页面

**收益**：Console 保持 **3 个页面**（`/types`、`/records`、`/endpoints`）+ 顶部标签切换，
不因外键增加导航层级。

**代价**：若用户只想看「所有分类」，要先进「数据条目」再切类型下拉——**多一步点击**。
考虑到分类类型数量少（webnav 也就 6 个分组），这一步可以接受。

**「被引用数」怎么算**：

```
1. 遍历所有 ShowType 的 fields，找出 type=reference 且 refTypeSlug=当前类型 的字段
2. 对每个这样的字段，统计有多少记录该字段值 = 目标记录的 metadata.name
3. 数据量小，用 listAll + 内存比对（与「不做字段过滤」的取舍一致）
4. 该列按需懒加载，不在列表初次渲染时全算，避免拖慢打开速度
```

### 5.6 三个页面的布局

```
控制台侧边菜单
└── 数据展示                    ← 唯一菜单项（group=content, priority=30）
     └── 页面顶部标签切换
          ├── 类型与字段  /show-data/types
          │    左：类型列表（名称 · 字段数 · 记录数）
          │    右：字段编辑器（拖拽排序 · 行内改 type/label/options）
          │
          ├── 数据条目    /show-data/records
          │    上：类型下拉 + 新建按钮
          │    中：记录表格（标题 · 各字段 · 权重 · 状态 · [被引用数]）
          │    弹窗：动态表单（控件由 fields 实时生成，含 referenceSelect）
          │
          └── 接口        /show-data/endpoints
               上：接口列表（路径 · 模式 · 类型/组数 · 状态）
               中：配置面板（single 选类型 | aggregate 逐组配置）
               下：调用地址 + 复制按钮
               弹窗：试调（输入参数 → 显示状态码/体积/耗时/JSON）
```

**为什么三个页面共用一个月菜单项**：否则左侧会多出三个同级项，挤占其他插件的菜单位置。
页面内用顶部标签切换，既保持可发现性，又不扩张导航。

---

## 六、关键流程

### 6.1 新增字段（端到端）

```
用户在 FieldEditor 点「新增字段」
  → 填 key/label/type/options → 保存
  → PUT /apis/show-data.halo.run/v1alpha1/showtypes/type-video
  → ShowType.spec.fields 数组多一项
  → 【不动代码，不重装插件】
  → RecordListView 打开动态表单 → 新控件出现
  → 公开接口下次请求 → fields 里出现新 key
```

### 6.2 公开接口请求（single）

```
GET /apis/api.show-data.halo.run/v1alpha1/showData/showVideos?limit=20
  → 权限：anonymous 角色有 showData 的 get
  → EndpointService.resolve("showVideos") → ShowEndpoint（启用）
  → 解析参数：limit=20, offset=0（未知参数忽略；sort 只允许 weight）
  → RecordService.list(typeSlug=video, offset=0, limit=20)
       → ListOptions(fieldQuery=and(equal("spec.typeSlug","video"), equal("spec.enabled", true)))
         + Sort.by("spec.weight").ascending()
       → listAll(...).skip(offset).take(limit)，total 用 countBy
  → ResponseAssembler.flatten（按当前字段定义 ∩ data，再按 ep.spec.fields 裁剪）
  → {path, mode, type, total, items[]}
  → Cache-Control: max-age=0, must-revalidate
```

### 6.3 aggregate 请求

```
GET .../showData/showCollection?groups.music.limit=5
  → ShowEndpoint.mode=aggregate, groups=[movies, music]
  → 按组顺序（concatMap）：
       movies: 无参数 → 默认 limit
       music : limit=5
  → 合并为 {path, mode:"aggregate", groups:{movies:{...}, music:{...}}}
```

### 6.4 删除保护

| 操作 | 前置检查 | 失败提示 |
|---|---|---|
| 删字段 | 无（数据保留，旧记录仍可编辑） | 二次确认即可 |
| 改类型 `slug` | 无记录、无接口引用、无其他类型的 `reference.refTypeSlug` 指向它 | slug 是记录 `typeSlug` 的关联键，改了会断链 |
| 删类型 | 记录数 = 0、无接口引用、**无其他类型的 `reference.refTypeSlug` 指向它** | 「还有 N 条数据 / 被 M 个接口引用 / 被 K 个字段引用」 |
| 删记录（分类） | 无其他记录引用 | 「被 N 条记录引用」 |
| 删接口 | 无 | — |

> **强制边界**：记录与类型的写/删在 console 端点内强制执行（`showtypes` / `showrecords` 标准 API 对 editor 只读）。
> 接口配置仍走标准 CRUD；分组 key 唯一性在公开接口读取时校验，重复 key 会返回 400 而不是静默覆盖。
> 接口删除仍是 Console 前置检查（只影响配置，不丢数据）。

---

## 七、错误处理与边界

### 7.1 状态码约定

| 场景 | 状态码 | 响应体 |
|---|---|---|
| 接口 path 不存在 / 未启用 | 404 | `{"error":"endpoint_not_found"}` |
| 类型不存在或已停用（配置错误） | 422 | `{"error":"type_not_found","typeSlug":"..."}` |
| 未知 / 保留参数 | **忽略参数，正常返回** | — |
| 畸形参数 | **忽略，正常返回** | — |
| 写入校验失败 | 400 | `{"error":"validation_failed","fields":{...}}` |
| slug / path / 组 key 重复 | 409 | `{"error":"duplicate","field":"spec.slug"}` |
| 删除被保护资源 | 409 | `{"error":"resource_in_use","records":N}` |

**原则**：读接口**宽容**（忽略坏参数），写接口**严格**（明确报错）。

### 7.2 空组与空数据

- aggregate 某组无数据 → 返回 `total: 0, items: []`，**不省略该键**
- single 无数据 → `total: 0, items: []`
- 记录缺字段 → 该 key 不出现（前端须容错）
- 记录 `enabled=false` → 不返回，且不计入 `total`；`enabled` 为 null 视为启用
- 已删除字段的历史值 → **不返回**（输出只认当前 `ShowType.spec.fields`）

### 7.3 插件停用后的行为

- 公开接口 404（匿名请求）
- 前端必须允许回退到静态兜底（需求「七」已定）
- Scheme 注销后数据仍在，重新启用可恢复

---

## 八、测试策略

### 8.1 单元测试

| 目标 | 用例 |
|---|---|
| `ListCodec` | 编解码往返、空项过滤、自定义分隔符 |
| `ParsedPage` / `toSort` | single / aggregate 前缀、缺失参数、畸形参数（`groups..limit`）、`weight` → `spec.weight` 映射 |
| `ResponseAssembler` | single / aggregate 结构、空组、白名单裁剪、**删除字段不输出**、`list` → 数组、`extras.*` 白名单、null weight 不 NPE |
| `RecordValidator` | 未知 key（新 key 拒绝、旧记录已删字段放行）、extras 重名、number 非数字、date 非法、select 越界、list 分隔符冲突、非 String 值拒绝 |

### 8.2 集成测试（需运行 Halo）

| 场景 | 断言 |
|---|---|
| 建类型 → 加字段 → 建记录 → 建接口 → 匿名访问 | 拿到正确数据 |
| 加字段后不重装 | 接口立即返回新字段 |
| aggregate 多组 | 各组独立 total/limit |
| 匿名访问 `showrecords` | 302/401/403（不返回数据） |
| editor 直接 `POST/PUT/DELETE showrecords` | 403（写入必须走 console 端点） |
| 记录 `enabled=false` | 公开接口 total 减 1 且不返回该条 |
| 重复 slug / path | 409 |
| 删除有数据的类型 | 409 |

### 8.3 手工验收

严格按需求文档第八章清单逐条执行，含「聚合模式专项」10 条与「通用性约束专项」C1–C5。

---

## 九、实施顺序

| 阶段 | 内容 | 产出 | 依赖 |
|---|---|---|---|
| **P1** | 脚手架、plugin.yaml、3 个 Extension、Scheme 注册 + 索引 | 插件能启动，模型可 CRUD | — |
| **P2** | ListCodec、RecordValidator、RecordService | 校验与查询逻辑可单测 | P1 |
| **P3** | 公开接口 single 模式 + ResponseAssembler | 匿名可读单类型数据 | P2 |
| **P3.5** | **外键**：reference 校验、删除保护、expand 展开 | 分类可独立管理并被引用 | P3 |
| **P4** | 权限模板 + 管理端校验端点 | 权限边界跑通 | P3 |
| **P5** | aggregate 模式 | 多组聚合可用 | P3 |
| **P6** | Console：类型与字段管理（含 reference 字段配置） | 加字段不改代码 | P4 |
| **P7** | Console：数据条目（动态表单 + 外键选择控件 + 被引用数列） | 后台可填数据，分类在此页管理 | P6 |
| **P8** | Console：接口管理 + 试调 | 后台可建接口 | P5 |
| **P9** | 前端组件接入 `/me` 与 `/video` + 静态兜底 | 视频数据可维护 | P3 |
| **P10** | 打包、装到 litx.cn、全量验收 | 上线 | P1–P9 |

**建议里程碑**：P1–P3 完成即是「最小可用」（能建模型、能手写数据、能匿名读）。
这样即使 P6–P8 的 UI 耗时较长，也能先把手写数据的接口跑通，验证架构正确性。

**P3.5 的外键为何放在 UI 之前**：外键是**数据结构能力**，不是界面功能。
校验与展开在服务端做对后，手写数据就能验证「分类改名不断链」「删分类被阻止」；
Console 的外键选择控件只是让填写更方便。

---

## 十、风险与对策（技术实现层）

| 风险 | 触发条件 | 对策 |
|---|---|---|
| 动态字段索引编码与查询不一致 | list 分隔符规则两处不同 | `ListCodec` 单一来源，索引与查询都调它，单测覆盖往返 |
| aggregate 并发查询打爆连接 | 组数多 + 数据量大 | 组数上限 6；每组 limit 独立；`concatMap` 顺序而非无限并发 |
| 索引条目膨胀 | 大量 list 字段 | 单记录字段数上限 200、list 元素上限 20 |
| Console 动态表单类型失配 | 字段 type 新增但前端未支持 | `FieldInput` 的 default 分支降级为 text，后台给出「未支持类型」提示 |
| 插件停用导致前台白屏 | 页面无兜底 | P9 必须先做兜底再切数据源 |
| 2.22 以下站点不可用 | requires 放宽过快 | 文档注明最低 2.22，实际测试以 2.27.3 为准 |

---

## 十一、与需求文档的对应

| 需求条目 | 设计落点 |
|---|---|
| 三个模型 / 无限类型 | 第二章 |
| 字段增删改查边界 | 1.2 + 4.3 校验 + 6.4 删除保护 |
| 无必填 + 数据质量四兜底 | 2.1 DynamicForm 写入 defaultValue、列表灰「—」、类型化控件、前端容错 |
| 不做嵌套 | 2.1 FieldDef 只支持 list，无 object |
| **外键（真关联）** | **3·补整章**：reference 类型、校验、删除保护、expand 展开 |
| ~~通用过滤~~ | **已取消**，改为前端全量取回后过滤（第三章决策记录） |
| aggregate 模式 | 4.4 + 4.5 |
| C1–C5 约束 | 0.2 原则表 + 各模型设计 |
| 前端兜底 | P9 顺序前置 |
| 验收清单 | 8.3 |

---

## 十二、已确认的实现取舍

### 12.1 列表/详情视图 → **不做 `showInList`（已决定）**

用户决定：**列表直接返回全部字段即可**。

因此 v1 不设字段级视图标记。公开接口默认返回该类型的全部**当前**字段（按定义 ∩ 数据，未填的不出现）；
`ShowEndpoint.spec.fields` 白名单仅用于**裁剪体积**，不是为了区分视图。

影响：字段定义少一个属性、组装逻辑少一处分支、前端少一个 `?detail=` 参数。
代价：若某类型字段很多（如 20+），列表接口会一次返回全部，需靠 `fields` 白名单手工裁剪。

### 12.2 管理端写入 → **走自定义端点（已确认）**

- **A（已采纳）**：走。能落实 key 合法性、`extras` 命名空间、list 分隔符、引用完整性、删除保护
- **B（不采纳）**：直接用自动 CRUD API。省一块代码，但后台能写入非法 key，且删除保护无法生效

> 因此 Role 模板里 editor 对 `showrecords` 只给 `get/list`，写/删统一走
> `console.api.show-data.halo.run/v1alpha1/records`（见 4.3 / 4.6）。

---

## 十三、实现落地说明（v1）

本章记录实际代码与上文设计的差异，避免后续维护者按旧结构找文件。

### 13.1 实际目录

```
build.gradle / settings.gradle / gradle.properties
src/main/java/cn/litx/showdata/
  ShowDataPlugin.java
  extension/  ShowType ShowRecord ShowEndpoint FieldDef GroupDef
  endpoint/   ShowDataPublicEndpoint ShowDataConsoleEndpoint ShowDataTypeConsoleEndpoint
  service/    TypeService RecordService EndpointService RecordValidator
              ReferenceService ResponseAssembler ApiException
  dto/        Paged
  util/       ListCodec Sorts Names
src/main/resources/plugin.yaml
src/main/resources/extensions/role-templates.yaml
ui/src/views/ShowDataView.vue
ui/src/components/TypesPanel.vue RecordsPanel.vue EndpointsPanel.vue
                 FieldEditor.vue DynamicForm.vue AttachmentInput.vue
                 ListInput.vue ReferenceSelect.vue EndpointTester.vue
ui/src/composables/useShowDataTypes.ts
ui/src/api/index.ts
scripts/dev.sh
```

### 13.2 与设计不同的取舍

- **动态表单不用 FormKit schema**：字段集是数据驱动的，附件 / 多值 / 外键需要自定义控件；实际用 Halo 组件 + 原生输入渲染，提交前统一转成 `Map<String,String>`。5.2 的 FormKit 映射保留为设计参考，不作为实现约束。
- **UI 请求层手写**：`ui/src/api/index.ts` 直接用 `axiosInstance` 调标准 CRUD / console 端点 / 公开接口。`generateApiClient` 已在 build.gradle 配置，后续可替换。
- **`list_image` 先按文本多值编辑**：接口输出仍是数组；逐项附件选择留待后续。
- **类型 / 记录删除保护**：在 console 端点内强制（记录数 / 接口引用 / 字段引用）；接口删除仍由 Console 前置检查。
- **本地开发**：`.tools/halo` + H2，固定端口 8096；`scripts/dev.sh` 自动启用插件。`plugin.yaml` 的 `requires` 为 `>=2.27.0`。

### 13.3 已验证流程

- 建类型 → 加字段 → 建记录 → 建接口 → 匿名读取；
- 空值合法、number/date/select 格式校验、默认值写入；
- `enabled` 过滤、`limit/offset/sort`、`weight` 排序与 tie-break；
- `list` → 数组、`extras` 白名单输出、删除字段不输出、旧字段更新放行；
- aggregate 多组独立 total/limit、未知组参数忽略；
- reference 校验、`expand` 一层展开、删除被引用记录 409；
- Console UI：三页加载、动态表单保存、外键下拉、接口试调、后台加字段即时生效。
