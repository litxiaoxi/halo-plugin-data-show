package cn.litx.showdata.mcp;

import cn.litx.showdata.extension.FieldDef;
import cn.litx.showdata.extension.GroupDef;
import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.extension.ShowGroup;
import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.EndpointService;
import cn.litx.showdata.service.EndpointWriteService;
import cn.litx.showdata.service.GroupService;
import cn.litx.showdata.service.GroupWriteService;
import cn.litx.showdata.service.RecordService;
import cn.litx.showdata.service.RecordValidator;
import cn.litx.showdata.service.ReferenceService;
import cn.litx.showdata.service.ResponseAssembler;
import cn.litx.showdata.service.TypeService;
import cn.litx.showdata.service.TypeWriteService;
import cn.litx.showdata.util.FieldTypes;
import cn.litx.showdata.util.ListCodec;
import cn.litx.showdata.util.Names;
import java.lang.reflect.Array;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.mcpserver.api.McpToolAnnotations;
import run.halo.mcpserver.api.McpToolDefinition;
import run.halo.mcpserver.api.McpToolException;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolProvider;
import run.halo.mcpserver.api.McpToolResult;

/**
 * MCP tools for managing Show Data types, records and public endpoints.
 *
 * <p>Tool names are local to this plugin; the MCP Server prefixes them with the
 * plugin id. Every tool requires an authenticated MCP caller; the per-key tool
 * whitelist is the primary authorization boundary.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class ShowDataMcpToolProvider implements McpToolProvider {

    private static final String CATEGORY = "数据展示";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 200;

    private static final Comparator<ShowRecord> RECORD_ORDER = Comparator
        .comparingInt((ShowRecord record) -> weightOf(record))
        .thenComparing(record -> createdAt(record), Comparator.nullsFirst(String::compareTo))
        .thenComparing(record -> record.getMetadata().getName());

    private final TypeService typeService;
    private final TypeWriteService typeWriteService;
    private final GroupService groupService;
    private final GroupWriteService groupWriteService;
    private final RecordService recordService;
    private final EndpointService endpointService;
    private final EndpointWriteService endpointWriteService;
    private final RecordValidator recordValidator;
    private final ReferenceService referenceService;
    private final ResponseAssembler responseAssembler;
    private final ReactiveExtensionClient client;

    private final AuthenticationTrustResolver authTrustResolver = new AuthenticationTrustResolverImpl();

    @Override
    public Flux<McpToolDefinition> tools() {
        return Flux.just(
            listTypes(),
            getType(),
            createType(),
            updateType(),
            deleteType(),
            listGroups(),
            getGroup(),
            createGroup(),
            updateGroup(),
            deleteGroup(),
            listRecords(),
            getRecord(),
            createRecord(),
            updateRecord(),
            deleteRecord(),
            listEndpoints(),
            getEndpoint(),
            createEndpoint(),
            updateEndpoint(),
            deleteEndpoint(),
            getPublicData()
        );
    }

    /* ------------------------------- types ------------------------------- */

    private McpToolDefinition listTypes() {
        return McpToolDefinition.builder()
            .name("list_types")
            .title("List show data types")
            .description("List every data type defined by the Show Data plugin. "
                + "Use get_type to inspect fields before creating or updating records.")
            .displayTitle("列出数据类型")
            .displayDescription("列出「数据展示」插件中定义的所有数据类型。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(), List.of()))
            .annotations(McpToolAnnotations.readOnly("List show data types"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> typeService.listAll()
                .concatMap(this::typeSummaryMono)
                .collectList()
                .map(types -> {
                    var body = new LinkedHashMap<String, Object>();
                    body.put("types", types);
                    body.put("total", types.size());
                    return body;
                })))
            .build();
    }

    private McpToolDefinition getType() {
        return McpToolDefinition.builder()
            .name("get_type")
            .title("Get show data type")
            .description("Get one data type by slug, including its field definitions "
                + "and current record count.")
            .displayTitle("读取数据类型")
            .displayDescription("按 slug 读取类型定义、字段和记录数量。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "slug", stringProperty("Type slug, for example video or nav-link.")
            ), List.of("slug")))
            .annotations(McpToolAnnotations.readOnly("Get show data type"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var slug = requireString(invocation, "slug");
                return typeService.findAny(slug)
                    .switchIfEmpty(Mono.error(notFound("类型", slug)))
                    .flatMap(this::typeDetailMono);
            }))
            .build();
    }

    private McpToolDefinition createType() {
        return McpToolDefinition.builder()
            .name("create_type")
            .title("Create show data type")
            .description("Create a data type with optional field definitions. Field keys "
                + "must be unique, lowercase and not reserved. The internal metadata.name "
                + "is generated from the slug.")
            .displayTitle("新建数据类型")
            .displayDescription("新建类型及字段定义；复用控制台的 key / slug / 引用校验。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "slug", stringProperty("Stable type identifier: lowercase letters, digits and hyphens."),
                "displayName", stringProperty("Human-readable type name."),
                "description", nullable(stringProperty("Optional console description.")),
                "group", nullable(stringProperty("Optional console grouping label, for example "
                    + "导航. Omit or null leaves the type ungrouped.")),
                "enabled", booleanProperty("Whether the type is enabled. Defaults to true."),
                "maxRecords", nullable(integerProperty("Maximum number of records, 1-1000. "
                    + "Omit or null for unlimited; 1 makes it a single site-configuration entry.",
                    1, 1000, null)),
                "fields", fieldsProperty("Field definitions to create. Omit for a type without fields.")
            ), List.of("slug", "displayName")))
            .annotations(new McpToolAnnotations(false, false, false, false, "Create show data type"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var slug = requireString(invocation, "slug");
                var displayName = requireString(invocation, "displayName");
                var description = optionalString(invocation, "description");
                var group = optionalString(invocation, "group");
                var enabled = optionalBoolean(invocation, "enabled");
                var maxRecords = optionalInt(invocation, "maxRecords");
                var fields = hasArg(invocation, "fields")
                    ? fieldArgs(invocation) : List.<FieldDef>of();
                var type = new ShowType();
                type.setMetadata(new Metadata());
                var spec = new ShowType.Spec();
                spec.setSlug(slug);
                spec.setDisplayName(displayName);
                spec.setDescription(description);
                spec.setGroup(group);
                spec.setEnabled(enabled == null ? true : enabled);
                spec.setMaxRecords(maxRecords);
                spec.setFields(fields);
                type.setSpec(spec);
                return typeWriteService.create(type)
                    .flatMap(this::typeDetailMono);
            }))
            .build();
    }

    private McpToolDefinition updateType() {
        return McpToolDefinition.builder()
            .name("update_type")
            .title("Update show data type")
            .description("Update a type identified by its current slug. Omitted properties are "
                + "kept; fields replaces the complete field list. newSlug renames the slug only "
                + "while no record, endpoint or field reference uses it.")
            .displayTitle("更新数据类型")
            .displayDescription("按当前 slug 更新类型；fields 为整组替换，newSlug 仅在无引用时可用。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "slug", stringProperty("Current type slug used to locate the type."),
                "newSlug", stringProperty("Optional new slug; blocked while the old slug is referenced."),
                "displayName", stringProperty("New human-readable name."),
                "description", nullable(stringProperty("New description; null clears it.")),
                "group", nullable(stringProperty("New console grouping label; null clears it.")),
                "enabled", booleanProperty("New enabled state."),
                "maxRecords", nullable(integerProperty("Maximum number of records, 1-1000. "
                    + "Omit to keep the current limit; null removes the limit.", 1, 1000, null)),
                "fields", fieldsProperty("Replacement field list. Omit to keep existing fields.")
            ), List.of("slug")))
            .annotations(new McpToolAnnotations(false, false, true, false, "Update show data type"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var slug = requireString(invocation, "slug");
                return typeService.findAny(slug)
                    .switchIfEmpty(Mono.error(notFound("类型", slug)))
                    .flatMap(type -> {
                        var spec = type.getSpec();
                        if (hasArg(invocation, "newSlug")) {
                            spec.setSlug(requireString(invocation, "newSlug"));
                        }
                        if (hasArg(invocation, "displayName")) {
                            spec.setDisplayName(requireString(invocation, "displayName"));
                        }
                        if (hasArg(invocation, "description")) {
                            spec.setDescription(optionalString(invocation, "description"));
                        }
                        if (hasArg(invocation, "group")) {
                            spec.setGroup(optionalString(invocation, "group"));
                        }
                        if (hasArg(invocation, "enabled")) {
                            spec.setEnabled(optionalBoolean(invocation, "enabled"));
                        }
                        if (hasArg(invocation, "maxRecords")) {
                            spec.setMaxRecords(optionalInt(invocation, "maxRecords"));
                        }
                        if (hasArg(invocation, "fields")) {
                            spec.setFields(fieldArgs(invocation));
                        }
                        return typeWriteService.update(type.getMetadata().getName(), type)
                            .flatMap(this::typeDetailMono);
                    });
            }))
            .build();
    }

    private McpToolDefinition deleteType() {
        return McpToolDefinition.builder()
            .name("delete_type")
            .title("Delete show data type")
            .description("Delete a type by slug. The type must have no records, endpoint "
                + "references or field references.")
            .displayTitle("删除数据类型")
            .displayDescription("按 slug 删除类型；仍有记录、接口或字段引用时拒绝删除。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "slug", stringProperty("Type slug to delete.")
            ), List.of("slug")))
            .annotations(new McpToolAnnotations(false, true, true, false, "Delete show data type"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var slug = requireString(invocation, "slug");
                return typeService.findAny(slug)
                    .switchIfEmpty(Mono.error(notFound("类型", slug)))
                    .flatMap(type -> typeWriteService.delete(type.getMetadata().getName())
                        .thenReturn(Map.<String, Object>of(
                            "deleted", true,
                            "slug", slug,
                            "name", type.getMetadata().getName())));
            }))
            .build();
    }

    /* ------------------------------- groups ------------------------------ */

    private McpToolDefinition listGroups() {
        return McpToolDefinition.builder()
            .name("list_groups")
            .title("List show data groups")
            .description("List the console groups used to organize data types, ordered by "
                + "sort order. Each group reports how many types are assigned to it.")
            .displayTitle("列出类型分组")
            .displayDescription("列出类型分组、排序和已分配的类型数量。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(), List.of()))
            .annotations(McpToolAnnotations.readOnly("List show data groups"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> Mono.zip(
                    groupService.listAll().collectList(),
                    typeService.listAll().collectList())
                .map(tuple -> {
                    var groups = new ArrayList<>(tuple.getT1());
                    groups.sort(groupOrder());
                    var types = tuple.getT2();
                    var items = groups.stream()
                        .map(group -> showGroupView(group, types))
                        .toList();
                    var body = new LinkedHashMap<String, Object>();
                    body.put("groups", items);
                    body.put("total", items.size());
                    return body;
                })))
            .build();
    }

    private McpToolDefinition getGroup() {
        return McpToolDefinition.builder()
            .name("get_group")
            .title("Get show data group")
            .description("Get one console group by display name or metadata name, including "
                + "its sort order and the types assigned to it.")
            .displayTitle("读取类型分组")
            .displayDescription("按分组名或 metadata.name 读取分组及其下属类型。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "group", stringProperty("Group display name (the value stored on types) "
                    + "or group metadata.name.")
            ), List.of("group")))
            .annotations(McpToolAnnotations.readOnly("Get show data group"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var key = requireString(invocation, "group");
                return findGroup(key)
                    .flatMap(group -> typeService.listAll().collectList()
                        .map(types -> groupDetailView(group, types)));
            }))
            .build();
    }

    private McpToolDefinition createGroup() {
        return McpToolDefinition.builder()
            .name("create_group")
            .title("Create show data group")
            .description("Create a console group for organizing data types. The display name "
                + "must be unique; types reference the group by this display name.")
            .displayTitle("新建类型分组")
            .displayDescription("新建类型分组；分组名唯一，类型按显示名引用分组。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "displayName", stringProperty("Group name, at most 40 characters."),
                "description", nullable(stringProperty("Optional group description, at most 200 characters.")),
                "order", nullable(integerProperty("Sort order, 0-9999; defaults to 100.", 0, 9999, null))
            ), List.of("displayName")))
            .annotations(new McpToolAnnotations(false, false, false, false, "Create show data group"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var group = new ShowGroup();
                var metadata = new Metadata();
                metadata.setName(Names.groupName());
                group.setMetadata(metadata);
                var spec = new ShowGroup.Spec();
                spec.setDisplayName(requireString(invocation, "displayName"));
                if (hasArg(invocation, "description")) {
                    spec.setDescription(optionalString(invocation, "description"));
                }
                if (hasArg(invocation, "order")) {
                    spec.setOrder(optionalInt(invocation, "order"));
                }
                group.setSpec(spec);
                return groupWriteService.create(group)
                    .flatMap(this::groupViewMono);
            }))
            .build();
    }

    private McpToolDefinition updateGroup() {
        return McpToolDefinition.builder()
            .name("update_group")
            .title("Update show data group")
            .description("Update a group identified by display name or metadata name. Omitted "
                + "properties are kept; renaming rewrites ShowType.spec.group on every "
                + "assigned type. description/order set to null clear the value.")
            .displayTitle("更新类型分组")
            .displayDescription("更新分组；重命名会同步改写所属类型，null 可清除说明或排序。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "group", stringProperty("Group display name or metadata.name used to locate it."),
                "displayName", stringProperty("New group name; assigned types are updated."),
                "description", nullable(stringProperty("New description; null clears it.")),
                "order", nullable(integerProperty("New sort order, 0-9999; null resets it to 100.", 0, 9999, null))
            ), List.of("group")))
            .annotations(new McpToolAnnotations(false, false, true, false, "Update show data group"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var key = requireString(invocation, "group");
                return findGroup(key).flatMap(group -> {
                    var spec = group.getSpec();
                    if (hasArg(invocation, "displayName")) {
                        spec.setDisplayName(requireString(invocation, "displayName"));
                    }
                    if (hasArg(invocation, "description")) {
                        spec.setDescription(optionalString(invocation, "description"));
                    }
                    if (hasArg(invocation, "order")) {
                        spec.setOrder(optionalInt(invocation, "order"));
                    }
                    return groupWriteService.update(group.getMetadata().getName(), group)
                        .flatMap(this::groupViewMono);
                });
            }))
            .build();
    }

    private McpToolDefinition deleteGroup() {
        return McpToolDefinition.builder()
            .name("delete_group")
            .title("Delete show data group")
            .description("Delete a group by display name or metadata name. Deletion is refused "
                + "while any type is still assigned to the group.")
            .displayTitle("删除类型分组")
            .displayDescription("删除分组；仍有类型属于该分组时拒绝删除。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "group", stringProperty("Group display name or metadata.name to delete.")
            ), List.of("group")))
            .annotations(new McpToolAnnotations(false, true, true, false, "Delete show data group"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var key = requireString(invocation, "group");
                return findGroup(key).flatMap(group -> groupWriteService
                    .delete(group.getMetadata().getName())
                    .thenReturn(Map.<String, Object>of(
                        "deleted", true,
                        "name", group.getMetadata().getName(),
                        "displayName", group.getSpec().getDisplayName())));
            }))
            .build();
    }

    /* ------------------------------ records ------------------------------ */

    private McpToolDefinition listRecords() {
        return McpToolDefinition.builder()
            .name("list_records")
            .title("List show data records")
            .description("List records, optionally filtered by type, enabled state or a "
                + "case-insensitive keyword. Records are ordered by weight (smallest first).")
            .displayTitle("列出数据条目")
            .displayDescription("按类型、启用状态或关键字列出条目，权重小的在前。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "type", stringProperty("Filter by type slug. Omit to list records of all types."),
                "enabled", booleanProperty("true only enabled records, false only disabled records."),
                "keyword", stringProperty("Case-insensitive text matched against name, title, data and extras."),
                "limit", integerProperty("Maximum records to return, 1-200.", 1, MAX_LIMIT, DEFAULT_LIMIT),
                "offset", integerProperty("Number of matching records to skip.", 0, null, 0)
            ), List.of()))
            .annotations(McpToolAnnotations.readOnly("List show data records"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var typeSlug = optionalString(invocation, "type");
                var enabled = optionalBoolean(invocation, "enabled");
                var keyword = optionalString(invocation, "keyword");
                var limit = clamp(intArg(invocation, "limit", DEFAULT_LIMIT), 1, MAX_LIMIT);
                var offset = Math.max(intArg(invocation, "offset", 0), 0);
                return typeService.listAll()
                    .collectMap(type -> type.getSpec().getSlug(), type -> type)
                    .flatMap(types -> {
                        if (typeSlug != null && !types.containsKey(typeSlug)) {
                            return Mono.error(notFound("类型", typeSlug));
                        }
                        Flux<ShowRecord> source = typeSlug == null
                            ? recordService.listAll()
                            : recordService.listByType(typeSlug);
                        return source
                            .filter(record -> enabled == null || isEnabled(record) == enabled)
                            .filter(record -> matchesKeyword(
                                record, types.get(record.getSpec().getTypeSlug()), keyword))
                            .collectList()
                            .map(records -> {
                                records.sort(RECORD_ORDER);
                                var items = records.stream()
                                    .skip(offset)
                                    .limit(limit)
                                    .map(record -> recordView(record,
                                        types.get(record.getSpec().getTypeSlug())))
                                    .toList();
                                var body = new LinkedHashMap<String, Object>();
                                body.put("total", records.size());
                                body.put("offset", offset);
                                body.put("limit", limit);
                                body.put("items", items);
                                return body;
                            });
                    });
            }))
            .build();
    }

    private McpToolDefinition getRecord() {
        return McpToolDefinition.builder()
            .name("get_record")
            .title("Get show data record")
            .description("Get one record by its metadata name, including all data values, "
                + "extras, weight and enabled state.")
            .displayTitle("读取数据条目")
            .displayDescription("按记录名读取条目的全部数据、extras、权重和状态。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "name", stringProperty("Record metadata.name, for example rec-1a2b3c4d.")
            ), List.of("name")))
            .annotations(McpToolAnnotations.readOnly("Get show data record"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var name = requireString(invocation, "name");
                return client.fetch(ShowRecord.class, name)
                    .switchIfEmpty(Mono.error(notFound("记录", name)))
                    .flatMap(record -> typeService.findAny(record.getSpec().getTypeSlug())
                        .map(type -> recordView(record, type))
                        .defaultIfEmpty(recordView(record, null)));
            }))
            .build();
    }

    private McpToolDefinition createRecord() {
        return McpToolDefinition.builder()
            .name("create_record")
            .title("Create show data record")
            .description("Create a record under an existing type. Data values may be strings, "
                + "numbers or booleans; arrays are joined with the field's list separator. "
                + "Validation (field keys, value formats, references) runs before saving.")
            .displayTitle("新建数据条目")
            .displayDescription("在指定类型下新建条目，保存前执行字段、格式和引用校验。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "type", stringProperty("Type slug, for example video."),
                "data", objectProperty("Values keyed by field key. Arrays are joined for list fields."),
                "extras", objectProperty("Opaque extra values keyed by extra name."),
                "weight", integerProperty("Sort weight; smaller first. Defaults to 100.", null, null, 100),
                "enabled", booleanProperty("Whether the record is returned by public endpoints. Defaults to true.")
            ), List.of("type")))
            .annotations(new McpToolAnnotations(false, false, false, false, "Create show data record"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var typeSlug = requireString(invocation, "type");
                var data = mapArg(invocation, "data");
                var extras = mapArg(invocation, "extras");
                var weight = optionalInt(invocation, "weight");
                var enabled = optionalBoolean(invocation, "enabled");
                return typeService.findAny(typeSlug)
                    .switchIfEmpty(Mono.error(notFound("类型", typeSlug)))
                    .flatMap(type -> {
                        var record = new ShowRecord();
                        var metadata = new Metadata();
                        metadata.setName(Names.recordName());
                        record.setMetadata(metadata);
                        var spec = new ShowRecord.Spec();
                        spec.setTypeSlug(typeSlug);
                        var values = new LinkedHashMap<String, String>();
                        applyValues(type, data, values);
                        spec.setData(values);
                        if (!extras.isEmpty()) {
                            var extraValues = new LinkedHashMap<String, String>();
                            applyExtras(extras, extraValues);
                            spec.setExtras(extraValues);
                        }
                        spec.setWeight(weight == null ? 100 : weight);
                        spec.setEnabled(enabled == null ? true : enabled);
                        record.setSpec(spec);
                        return recordValidator.validate(record, null)
                            .flatMap(client::create)
                            .map(saved -> recordView(saved, type));
                    });
            }))
            .build();
    }

    private McpToolDefinition updateRecord() {
        return McpToolDefinition.builder()
            .name("update_record")
            .title("Update show data record")
            .description("Update a record by metadata name. The data map is merged: omitted "
                + "keys keep their value and a null value removes the key. Empty strings remain valid.")
            .displayTitle("更新数据条目")
            .displayDescription("按记录名更新条目；data 为合并语义，null 值表示删除该字段值。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "name", stringProperty("Record metadata.name."),
                "data", objectProperty("Field values to merge; null removes a key."),
                "extras", objectProperty("Extra values to merge; null removes a key."),
                "weight", integerProperty("New sort weight.", null, null, null),
                "enabled", booleanProperty("New enabled state.")
            ), List.of("name")))
            .annotations(new McpToolAnnotations(false, false, true, false, "Update show data record"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var name = requireString(invocation, "name");
                var hasData = hasArg(invocation, "data");
                var data = mapArg(invocation, "data");
                var hasExtras = hasArg(invocation, "extras");
                var extras = mapArg(invocation, "extras");
                var hasWeight = hasArg(invocation, "weight");
                var weight = optionalInt(invocation, "weight");
                var hasEnabled = hasArg(invocation, "enabled");
                var enabled = optionalBoolean(invocation, "enabled");
                return client.fetch(ShowRecord.class, name)
                    .switchIfEmpty(Mono.error(notFound("记录", name)))
                    .flatMap(record -> {
                        var typeSlug = record.getSpec().getTypeSlug();
                        return typeService.findAny(typeSlug)
                            .switchIfEmpty(Mono.error(notFound("类型", typeSlug)))
                            .flatMap(type -> {
                                var oldSnapshot = snapshot(record);
                                var spec = record.getSpec();
                                if (hasData) {
                                    var values = spec.getData() == null
                                        ? new LinkedHashMap<String, String>()
                                        : new LinkedHashMap<>(spec.getData());
                                    applyValues(type, data, values);
                                    spec.setData(values);
                                }
                                if (hasExtras) {
                                    var extraValues = spec.getExtras() == null
                                        ? new LinkedHashMap<String, String>()
                                        : new LinkedHashMap<>(spec.getExtras());
                                    applyExtras(extras, extraValues);
                                    spec.setExtras(extraValues.isEmpty() ? null : extraValues);
                                }
                                if (hasWeight) {
                                    spec.setWeight(weight);
                                }
                                if (hasEnabled) {
                                    spec.setEnabled(enabled);
                                }
                                return recordValidator.validate(record, oldSnapshot)
                                    .flatMap(client::update)
                                    .map(saved -> recordView(saved, type));
                            });
                    });
            }))
            .build();
    }

    private McpToolDefinition deleteRecord() {
        return McpToolDefinition.builder()
            .name("delete_record")
            .title("Delete show data record")
            .description("Delete a record by metadata name. Deletion is refused while another "
                + "record still references it.")
            .displayTitle("删除数据条目")
            .displayDescription("按记录名删除条目；被其他数据引用时拒绝删除。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "name", stringProperty("Record metadata.name.")
            ), List.of("name")))
            .annotations(new McpToolAnnotations(false, true, true, false, "Delete show data record"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var name = requireString(invocation, "name");
                return client.fetch(ShowRecord.class, name)
                    .switchIfEmpty(Mono.error(notFound("记录", name)))
                    .flatMap(record -> referenceService
                        .countReferences(record.getSpec().getTypeSlug(), name)
                        .flatMap(count -> {
                            if (count > 0) {
                                return Mono.error(new McpToolException("CONFLICT",
                                    "记录被 " + count + " 条其他数据引用，无法删除"));
                            }
                            return client.delete(record)
                                .thenReturn(Map.<String, Object>of(
                                    "deleted", true, "name", name));
                        }));
            }))
            .build();
    }

    /* ----------------------------- endpoints ----------------------------- */

    private McpToolDefinition listEndpoints() {
        return McpToolDefinition.builder()
            .name("list_endpoints")
            .title("List show data endpoints")
            .description("List public Show Data endpoints with their mode, type, groups, "
                + "field whitelist and limits.")
            .displayTitle("列出公开接口")
            .displayDescription("列出公开接口的模式、类型、分组、返回字段和限制。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(), List.of()))
            .annotations(McpToolAnnotations.readOnly("List show data endpoints"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> endpointService.listAll()
                .map(this::endpointView)
                .collectList()
                .map(endpoints -> {
                    var body = new LinkedHashMap<String, Object>();
                    body.put("endpoints", endpoints);
                    body.put("total", endpoints.size());
                    return body;
                })))
            .build();
    }

    private McpToolDefinition getEndpoint() {
        return McpToolDefinition.builder()
            .name("get_endpoint")
            .title("Get show data endpoint")
            .description("Get one public endpoint by path, including mode, type, fields, "
                + "groups, limits and enabled state.")
            .displayTitle("读取公开接口")
            .displayDescription("按路径读取接口的完整配置。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "path", stringProperty("Endpoint path, for example showVideos.")
            ), List.of("path")))
            .annotations(McpToolAnnotations.readOnly("Get show data endpoint"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var path = requireString(invocation, "path");
                return endpointService.findAny(path)
                    .switchIfEmpty(Mono.error(notFound("公开接口", path)))
                    .map(this::endpointView);
            }))
            .build();
    }

    private McpToolDefinition createEndpoint() {
        return McpToolDefinition.builder()
            .name("create_endpoint")
            .title("Create show data endpoint")
            .description("Create a public endpoint. single mode needs typeSlug; aggregate mode "
                + "needs at least one group. Field whitelists must reference existing type fields.")
            .displayTitle("新建公开接口")
            .displayDescription("新建 single / aggregate 接口；校验路径、类型、分组与返回字段。")
            .category(CATEGORY)
            .inputSchema(objectSchema(endpointProperties(false), List.of("path")))
            .annotations(new McpToolAnnotations(false, false, false, false, "Create show data endpoint"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var endpoint = new ShowEndpoint();
                endpoint.setMetadata(new Metadata());
                var spec = new ShowEndpoint.Spec();
                applyEndpointSpec(invocation, spec, true);
                endpoint.setSpec(spec);
                return endpointWriteService.create(endpoint)
                    .map(this::endpointView);
            }))
            .build();
    }

    private McpToolDefinition updateEndpoint() {
        return McpToolDefinition.builder()
            .name("update_endpoint")
            .title("Update show data endpoint")
            .description("Update an endpoint identified by its current path. Omitted properties "
                + "are kept; fields/groups replace their full lists, and newPath renames the path.")
            .displayTitle("更新公开接口")
            .displayDescription("按当前路径更新接口；fields/groups 为整组替换，newPath 可改路径。")
            .category(CATEGORY)
            .inputSchema(objectSchema(endpointProperties(true), List.of("path")))
            .annotations(new McpToolAnnotations(false, false, true, false, "Update show data endpoint"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var path = requireString(invocation, "path");
                return endpointService.findAny(path)
                    .switchIfEmpty(Mono.error(notFound("公开接口", path)))
                    .flatMap(endpoint -> {
                        applyEndpointSpec(invocation, endpoint.getSpec(), false);
                        return endpointWriteService
                            .update(endpoint.getMetadata().getName(), endpoint)
                            .map(this::endpointView);
                    });
            }))
            .build();
    }

    private McpToolDefinition deleteEndpoint() {
        return McpToolDefinition.builder()
            .name("delete_endpoint")
            .title("Delete show data endpoint")
            .description("Delete an endpoint by path. This only removes the public route "
                + "configuration; records and types are not touched.")
            .displayTitle("删除公开接口")
            .displayDescription("按路径删除接口；只删除公开路由配置，不影响记录和类型。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "path", stringProperty("Endpoint path to delete.")
            ), List.of("path")))
            .annotations(new McpToolAnnotations(false, true, true, false, "Delete show data endpoint"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var path = requireString(invocation, "path");
                return endpointService.findAny(path)
                    .switchIfEmpty(Mono.error(notFound("公开接口", path)))
                    .flatMap(endpoint -> endpointWriteService
                        .delete(endpoint.getMetadata().getName())
                        .thenReturn(Map.<String, Object>of(
                            "deleted", true,
                            "path", path,
                            "name", endpoint.getMetadata().getName())));
            }))
            .build();
    }

    private McpToolDefinition getPublicData() {
        return McpToolDefinition.builder()
            .name("get_public_data")
            .title("Read public show data")
            .description("Assemble the same response as GET /showData/{path}, using the "
                + "endpoint's enabled records and field whitelist. Useful to preview what "
                + "the public site will receive.")
            .displayTitle("读取公开数据")
            .displayDescription("按公开接口的组装规则返回数据，用于预览站点实际拿到的内容。")
            .category(CATEGORY)
            .inputSchema(objectSchema(Map.of(
                "path", stringProperty("Public endpoint path, for example showVideos."),
                "limit", integerProperty("Requested limit for single endpoints.", 1, MAX_LIMIT, null),
                "offset", integerProperty("Requested offset for single endpoints.", 0, null, null),
                "sort", stringProperty("weight.asc or weight.desc when the endpoint allows sorting."),
                "expand", stringProperty("Comma-separated reference field keys to expand (max 3)."),
                "params", objectProperty("Extra query parameters, for example groups.movies.limit.")
            ), List.of("path")))
            .annotations(McpToolAnnotations.readOnly("Read public show data"))
            .permission(this::authenticated)
            .handler(invocation -> run(() -> {
                var path = requireString(invocation, "path");
                var params = new LinkedMultiValueMap<String, String>();
                mapArg(invocation, "params").forEach((key, value) -> addQuery(params, key, value));
                if (hasArg(invocation, "limit")) {
                    setQuery(params, "limit", optionalInt(invocation, "limit"));
                }
                if (hasArg(invocation, "offset")) {
                    setQuery(params, "offset", optionalInt(invocation, "offset"));
                }
                if (hasArg(invocation, "sort")) {
                    setQuery(params, "sort", optionalString(invocation, "sort"));
                }
                if (hasArg(invocation, "expand")) {
                    setQuery(params, "expand", optionalString(invocation, "expand"));
                }
                return endpointService.resolve(path)
                    .switchIfEmpty(Mono.error(notFound("公开接口", path)))
                    .flatMap(endpoint -> responseAssembler.assemble(endpoint, params));
            }))
            .build();
    }

    /* --------------------------- serialization --------------------------- */

    private Map<String, Object> typeSummary(ShowType type) {
        var spec = type.getSpec();
        var result = new LinkedHashMap<String, Object>();
        result.put("name", type.getMetadata().getName());
        result.put("slug", spec.getSlug());
        result.put("displayName", spec.getDisplayName());
        putIfNotNull(result, "description", spec.getDescription());
        putIfNotNull(result, "group", spec.getGroup());
        result.put("enabled", !Boolean.FALSE.equals(spec.getEnabled()));
        putIfNotNull(result, "maxRecords", spec.getMaxRecords());
        result.put("fieldCount", spec.getFields() == null ? 0 : spec.getFields().size());
        return result;
    }

    private Mono<Map<String, Object>> typeSummaryMono(ShowType type) {
        return recordService.countByType(type.getSpec().getSlug())
            .map(count -> {
                var result = typeSummary(type);
                result.put("recordCount", count);
                return result;
            });
    }

    private Mono<Map<String, Object>> typeDetailMono(ShowType type) {
        var slug = type.getSpec().getSlug();
        return Mono.zip(
            recordService.countByType(slug),
            referenceService.countEndpointReferences(slug),
            referenceService.countFieldReferences(slug))
            .map(tuple -> typeDetail(type, tuple.getT1(), tuple.getT2(), tuple.getT3()));
    }

    private Map<String, Object> typeDetail(ShowType type, long recordCount,
        long endpointCount, long fieldReferenceCount) {
        var result = typeSummary(type);
        result.put("recordCount", recordCount);
        result.put("endpointCount", endpointCount);
        result.put("fieldReferenceCount", fieldReferenceCount);
        var fields = type.getSpec().getFields();
        result.put("fields", fields == null
            ? List.of()
            : fields.stream().map(this::fieldView).toList());
        return result;
    }

    private Mono<Map<String, Object>> groupViewMono(ShowGroup group) {
        return typeService.listAll().collectList()
            .map(types -> showGroupView(group, types));
    }

    private Map<String, Object> showGroupView(ShowGroup group, List<ShowType> types) {
        var spec = group.getSpec();
        var result = new LinkedHashMap<String, Object>();
        result.put("name", group.getMetadata().getName());
        result.put("displayName", spec.getDisplayName());
        result.put("order", groupOrderOf(group));
        putIfNotNull(result, "description", spec.getDescription());
        result.put("typeCount", assignedTypes(group, types).size());
        return result;
    }

    private Map<String, Object> groupDetailView(ShowGroup group, List<ShowType> types) {
        var result = showGroupView(group, types);
        result.put("types", assignedTypes(group, types).stream()
            .map(type -> {
                var item = new LinkedHashMap<String, Object>();
                item.put("name", type.getMetadata().getName());
                item.put("slug", type.getSpec().getSlug());
                item.put("displayName", type.getSpec().getDisplayName());
                item.put("enabled", !Boolean.FALSE.equals(type.getSpec().getEnabled()));
                return (Map<String, Object>) item;
            })
            .toList());
        return result;
    }

    private static List<ShowType> assignedTypes(ShowGroup group, List<ShowType> types) {
        var displayName = group.getSpec().getDisplayName();
        return types.stream()
            .filter(type -> type.getSpec() != null
                && Objects.equals(displayName, type.getSpec().getGroup()))
            .toList();
    }

    private static int groupOrderOf(ShowGroup group) {
        var order = group.getSpec().getOrder();
        return order == null ? 100 : order;
    }

    /** Mirrors the console: sort order first (null as 100), then Chinese display name. */
    private static Comparator<ShowGroup> groupOrder() {
        var collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        return Comparator.comparingInt(ShowDataMcpToolProvider::groupOrderOf)
            .thenComparing(group -> group.getSpec().getDisplayName(), collator);
    }

    private Mono<ShowGroup> findGroup(String key) {
        var needle = key.trim();
        return groupService.listAll()
            .filter(group -> matchesGroup(group, needle))
            .next()
            .switchIfEmpty(Mono.error(notFound("分组", needle)));
    }

    private static boolean matchesGroup(ShowGroup group, String key) {
        if (group.getMetadata() != null && key.equals(group.getMetadata().getName())) {
            return true;
        }
        var spec = group.getSpec();
        return spec != null && spec.getDisplayName() != null
            && key.equals(spec.getDisplayName().trim());
    }

    private Map<String, Object> fieldView(FieldDef field) {
        var result = new LinkedHashMap<String, Object>();
        result.put("key", field.getKey());
        result.put("label", field.getLabel());
        result.put("type", field.getType());
        putIfNotNull(result, "itemType",
            FieldTypes.itemTypeOf(field.getType(), field.getItemType()));
        putIfNotNull(result, "defaultValue", field.getDefaultValue());
        if (field.getOptions() != null && !field.getOptions().isEmpty()) {
            result.put("options", field.getOptions());
        }
        putIfNotNull(result, "listSeparator", field.getListSeparator());
        putIfNotNull(result, "maxItems", field.getMaxItems());
        putIfNotNull(result, "placeholder", field.getPlaceholder());
        putIfNotNull(result, "help", field.getHelp());
        putIfNotNull(result, "order", field.getOrder());
        putIfNotNull(result, "refTypeSlug", field.getRefTypeSlug());
        putIfNotNull(result, "multiple", field.getMultiple());
        putIfNotNull(result, "refDisplayField", field.getRefDisplayField());
        return result;
    }

    private Map<String, Object> recordView(ShowRecord record, ShowType type) {
        var spec = record.getSpec();
        var result = new LinkedHashMap<String, Object>();
        result.put("name", record.getMetadata().getName());
        result.put("type", spec.getTypeSlug());
        result.put("title", titleOf(record, type));
        result.put("weight", weightOf(record));
        result.put("enabled", isEnabled(record));
        result.put("data", spec.getData() == null
            ? Map.of()
            : new LinkedHashMap<>(spec.getData()));
        if (spec.getExtras() != null && !spec.getExtras().isEmpty()) {
            result.put("extras", new LinkedHashMap<>(spec.getExtras()));
        }
        var createdAt = createdAt(record);
        if (createdAt != null) {
            result.put("createdAt", createdAt);
        }
        return result;
    }

    private Map<String, Object> endpointView(ShowEndpoint endpoint) {
        var spec = endpoint.getSpec();
        var result = new LinkedHashMap<String, Object>();
        result.put("name", endpoint.getMetadata().getName());
        result.put("path", spec.getPath());
        putIfNotNull(result, "publicPath",
            spec.getPath() == null ? null : "/showData/" + spec.getPath());
        result.put("mode", spec.getMode() == null ? "single" : spec.getMode());
        result.put("enabled", !Boolean.FALSE.equals(spec.getEnabled()));
        putIfNotNull(result, "typeSlug", spec.getTypeSlug());
        if (spec.getFields() != null && !spec.getFields().isEmpty()) {
            result.put("fields", spec.getFields());
        }
        if (spec.getGroups() != null && !spec.getGroups().isEmpty()) {
            result.put("groups", spec.getGroups().stream().map(this::groupView).toList());
        }
        result.put("maxLimit", spec.getMaxLimit() == null ? 100 : spec.getMaxLimit());
        result.put("allowSort", !Boolean.FALSE.equals(spec.getAllowSort()));
        putIfNotNull(result, "defaultSort", spec.getDefaultSort());
        putIfNotNull(result, "description", spec.getDescription());
        return result;
    }

    private Map<String, Object> groupView(GroupDef group) {
        var result = new LinkedHashMap<String, Object>();
        result.put("key", group.getKey() == null || group.getKey().isBlank()
            ? group.getTypeSlug() : group.getKey());
        result.put("typeSlug", group.getTypeSlug());
        if (group.getFields() != null && !group.getFields().isEmpty()) {
            result.put("fields", group.getFields());
        }
        putIfNotNull(result, "limit", group.getLimit());
        putIfNotNull(result, "defaultSort", group.getDefaultSort());
        return result;
    }

    private static String titleOf(ShowRecord record, ShowType type) {
        var data = record.getSpec().getData();
        if (type != null && type.getSpec() != null
            && type.getSpec().getFields() != null && data != null) {
            FieldDef fallback = null;
            for (var field : type.getSpec().getFields()) {
                if ("title".equals(field.getKey())) {
                    fallback = field;
                    break;
                }
                if (fallback == null
                    && ("text".equals(field.getType()) || "textarea".equals(field.getType()))) {
                    fallback = field;
                }
            }
            if (fallback != null) {
                var value = data.get(fallback.getKey());
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        return record.getMetadata() == null || record.getMetadata().getName() == null
            ? "" : record.getMetadata().getName();
    }

    /* ------------------------------ mapping ------------------------------ */

    private void applyValues(ShowType type, Map<String, Object> input,
        Map<String, String> target) {
        for (var entry : input.entrySet()) {
            if (entry.getValue() == null) {
                target.remove(entry.getKey());
                continue;
            }
            target.put(entry.getKey(), encodeValue(type, entry.getKey(), entry.getValue()));
        }
    }

    private String encodeValue(ShowType type, String key, Object value) {
        if (value instanceof Map<?, ?>) {
            throw new McpToolException("INVALID_ARGUMENT",
                "字段 " + key + " 的值不能是对象");
        }
        var field = fieldByKey(type).get(key);
        if (value instanceof Iterable<?> items) {
            var values = new ArrayList<String>();
            items.forEach(item -> {
                if (item != null) {
                    values.add(String.valueOf(item));
                }
            });
            return encodeList(key, field, values);
        }
        if (value.getClass().isArray()) {
            var length = Array.getLength(value);
            var items = new ArrayList<String>(length);
            for (var index = 0; index < length; index += 1) {
                items.add(String.valueOf(Array.get(value, index)));
            }
            return encodeList(key, field, items);
        }
        return String.valueOf(value);
    }

    /**
     * Mirrors the console list editor: an item containing the separator would be
     * split into extra values on read, so reject it instead of silently reshaping.
     */
    private static String encodeList(String key, FieldDef field, List<String> values) {
        var separator = ListCodec.separator(
            field == null ? null : field.getListSeparator());
        for (var value : values) {
            if (value.contains(separator)) {
                throw new McpToolException("INVALID_ARGUMENT",
                    "字段 " + key + " 的单值不能包含分隔符「" + separator + "」");
            }
        }
        return ListCodec.encode(values, separator);
    }

    private void applyExtras(Map<String, Object> input, Map<String, String> target) {
        for (var entry : input.entrySet()) {
            if (entry.getValue() == null) {
                target.remove(entry.getKey());
                continue;
            }
            target.put(entry.getKey(), encodeExtra(entry.getKey(), entry.getValue()));
        }
    }

    private String encodeExtra(String key, Object value) {
        if (value instanceof Map<?, ?>) {
            throw new McpToolException("INVALID_ARGUMENT",
                "extras." + key + " 的值不能是对象");
        }
        if (value instanceof Iterable<?> items) {
            var values = new ArrayList<String>();
            items.forEach(item -> values.add(String.valueOf(item)));
            return String.join(",", values);
        }
        if (value.getClass().isArray()) {
            var length = Array.getLength(value);
            var items = new ArrayList<String>(length);
            for (var index = 0; index < length; index += 1) {
                items.add(String.valueOf(Array.get(value, index)));
            }
            return String.join(",", items);
        }
        return String.valueOf(value);
    }

    private static Map<String, FieldDef> fieldByKey(ShowType type) {
        if (type == null || type.getSpec() == null || type.getSpec().getFields() == null) {
            return Map.of();
        }
        var result = new LinkedHashMap<String, FieldDef>();
        for (var field : type.getSpec().getFields()) {
            result.putIfAbsent(field.getKey(), field);
        }
        return result;
    }

    private ShowRecord snapshot(ShowRecord source) {
        var copy = new ShowRecord();
        var spec = new ShowRecord.Spec();
        spec.setTypeSlug(source.getSpec().getTypeSlug());
        spec.setData(source.getSpec().getData() == null
            ? null : new LinkedHashMap<>(source.getSpec().getData()));
        copy.setSpec(spec);
        copy.setMetadata(new Metadata());
        return copy;
    }

    private static boolean matchesKeyword(ShowRecord record, ShowType type, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        var needle = keyword.toLowerCase(Locale.ROOT);
        if (contains(record.getMetadata().getName(), needle)) {
            return true;
        }
        if (contains(titleOf(record, type), needle)) {
            return true;
        }
        var data = record.getSpec().getData();
        if (data != null && data.values().stream().anyMatch(value -> contains(value, needle))) {
            return true;
        }
        var extras = record.getSpec().getExtras();
        return extras != null && extras.values().stream().anyMatch(value -> contains(value, needle));
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static int weightOf(ShowRecord record) {
        return record.getSpec().getWeight() == null ? 100 : record.getSpec().getWeight();
    }

    private static boolean isEnabled(ShowRecord record) {
        return !Boolean.FALSE.equals(record.getSpec().getEnabled());
    }

    private static String createdAt(ShowRecord record) {
        if (record.getMetadata() == null
            || record.getMetadata().getCreationTimestamp() == null) {
            return null;
        }
        return record.getMetadata().getCreationTimestamp().toString();
    }

    private static void putIfNotNull(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /* ---------------------------- invocation ----------------------------- */

    private Mono<Boolean> authenticated(McpToolInvocation invocation) {
        return ReactiveSecurityContextHolder.getContext()
            .map(context -> context.getAuthentication())
            .map(authTrustResolver::isAuthenticated)
            .defaultIfEmpty(false);
    }

    private Mono<McpToolResult> run(Supplier<Mono<Map<String, Object>>> action) {
        return Mono.defer(action)
            .map(McpToolResult::success)
            .onErrorResume(McpToolException.class, error -> Mono.just(
                McpToolResult.error(error.code(), message(error.getMessage()))))
            .onErrorResume(ApiException.class, error -> Mono.just(
                McpToolResult.error(apiCode(error), apiMessage(error))))
            .onErrorResume(error -> {
                log.error("Show Data MCP tool failed", error);
                return Mono.just(McpToolResult.error("INTERNAL_ERROR", "操作失败"));
            });
    }

    private static String apiCode(ApiException error) {
        var status = error.getStatus();
        if (status == HttpStatus.NOT_FOUND || status == HttpStatus.UNPROCESSABLE_ENTITY) {
            return "NOT_FOUND";
        }
        if (status == HttpStatus.CONFLICT) {
            return "CONFLICT";
        }
        if (status == HttpStatus.BAD_REQUEST) {
            return "INVALID_ARGUMENT";
        }
        return "INTERNAL_ERROR";
    }

    private static String message(String value) {
        return value == null || value.isBlank() ? "操作失败" : value;
    }

    /** Include validation details (field key, value) so an agent can correct the call. */
    private static String apiMessage(ApiException error) {
        var details = new ArrayList<String>();
        error.getBody().forEach((key, value) -> {
            if (!"error".equals(key) && !"message".equals(key)) {
                details.add(key + "=" + value);
            }
        });
        var base = message(error.getMessage());
        return details.isEmpty() ? base : base + "（" + String.join(", ", details) + "）";
    }

    private static McpToolException notFound(String what, String value) {
        return new McpToolException("NOT_FOUND",
            what + "不存在：" + (value == null ? "" : value));
    }

    private static boolean hasArg(McpToolInvocation invocation, String key) {
        return invocation.arguments().containsKey(key);
    }

    private static String requireString(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new McpToolException("INVALID_ARGUMENT", key + " 不能为空");
        }
        return String.valueOf(value).trim();
    }

    private static String optionalString(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (value == null) {
            return null;
        }
        var text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static Integer optionalInt(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        var text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException error) {
            throw new McpToolException("INVALID_ARGUMENT", key + " 必须是整数");
        }
    }

    private static int intArg(McpToolInvocation invocation, String key, int fallback) {
        var value = optionalInt(invocation, key);
        return value == null ? fallback : value;
    }

    private static Boolean optionalBoolean(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        var text = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        throw new McpToolException("INVALID_ARGUMENT", key + " 必须是 true 或 false");
    }

    private static Map<String, Object> mapArg(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new McpToolException("INVALID_ARGUMENT", key + " 必须是对象");
        }
        var result = new LinkedHashMap<String, Object>();
        map.forEach((entryKey, entryValue) ->
            result.put(String.valueOf(entryKey), entryValue));
        return result;
    }

    private static void addQuery(MultiValueMap<String, String> params, String key,
        Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Iterable<?> items) {
            items.forEach(item -> params.add(key, String.valueOf(item)));
            return;
        }
        if (value.getClass().isArray()) {
            var length = Array.getLength(value);
            for (var index = 0; index < length; index += 1) {
                params.add(key, String.valueOf(Array.get(value, index)));
            }
            return;
        }
        params.add(key, String.valueOf(value));
    }

    private static void setQuery(MultiValueMap<String, String> params, String key,
        Object value) {
        params.remove(key);
        addQuery(params, key, value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /* --------------------------- tool schemas ---------------------------- */

    private static Map<String, Object> objectSchema(Map<String, Object> properties,
        List<String> required) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        schema.put("additionalProperties", false);
        return schema;
    }

    /**
     * Allows an explicit JSON null so "null clears it" survives MCP schema validation.
     *
     * <p>Uses {@code anyOf} instead of {@code type: [..., "null"]}: the MCP Server's
     * networknt/Jackson 3 validator throws on array-typed {@code type}, which rejects
     * every call for the tool.</p>
     */
    private static Map<String, Object> nullable(Map<String, Object> property) {
        var type = property.remove("type");
        if (type instanceof String text) {
            property.put("anyOf", List.of(Map.of("type", text), Map.of("type", "null")));
        }
        return property;
    }

    private static Map<String, Object> stringProperty(String description) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "string");
        property.put("description", description);
        return property;
    }

    private static Map<String, Object> booleanProperty(String description) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "boolean");
        property.put("description", description);
        return property;
    }

    private static Map<String, Object> integerProperty(String description, Integer minimum,
        Integer maximum, Integer defaultValue) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "integer");
        property.put("description", description);
        putIfNotNull(property, "minimum", minimum);
        putIfNotNull(property, "maximum", maximum);
        putIfNotNull(property, "default", defaultValue);
        return property;
    }

    private static Map<String, Object> objectProperty(String description) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "object");
        property.put("description", description);
        property.put("additionalProperties", Map.of());
        return property;
    }

    private static Map<String, Object> fieldsProperty(String description) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "array");
        property.put("description", description);
        property.put("items", fieldSchema());
        return property;
    }

    private static Map<String, Object> fieldSchema() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("key", stringProperty(
            "Unique field key used in record data; lowercase letter first, letters/digits/underscore."));
        properties.put("label", stringProperty("Field label shown in the console and generated forms."));
        properties.put("type", enumProperty("Control type.", FieldTypes.ALL));
        properties.put("itemType", enumProperty(
            "Item type for list fields; defaults to text. Legacy list_image implies image.",
            FieldTypes.LIST_ITEM_TYPES));
        properties.put("defaultValue", stringProperty("Value written when a new record leaves this field empty."));
        properties.put("placeholder", stringProperty("Input placeholder shown in generated forms."));
        properties.put("help", stringProperty("Help text shown under the field."));
        properties.put("order", integerProperty("Display order; defaults to the array index.", 0, null, null));
        properties.put("listSeparator", stringProperty(
            "Separator for list fields (including legacy list_image) and multiple references; defaults to |."));
        properties.put("maxItems", integerProperty("Maximum list items; defaults to 20.", 1, null, null));
        properties.put("options", stringArrayProperty("Allowed values when type is select."));
        properties.put("refTypeSlug", stringProperty("Target type slug when type is reference."));
        properties.put("multiple", booleanProperty("Whether a reference points at multiple records."));
        properties.put("refDisplayField", stringProperty("Target field used to label referenced records."));
        return objectSchema(properties, List.of("key", "label", "type"));
    }

    private static Map<String, Object> enumProperty(String description, List<String> values) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "string");
        property.put("description", description);
        property.put("enum", values);
        return property;
    }

    private static Map<String, Object> stringArrayProperty(String description) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "array");
        property.put("description", description);
        property.put("items", stringProperty("One value."));
        return property;
    }

    /* --------------------------- endpoint fields -------------------------- */

    private static void applyEndpointSpec(McpToolInvocation invocation,
        ShowEndpoint.Spec spec, boolean create) {
        if (create) {
            spec.setPath(requireString(invocation, "path"));
            spec.setMode(hasArg(invocation, "mode")
                ? requireString(invocation, "mode") : "single");
        } else {
            if (hasArg(invocation, "newPath")) {
                spec.setPath(requireString(invocation, "newPath"));
            }
            if (hasArg(invocation, "mode")) {
                spec.setMode(requireString(invocation, "mode"));
            }
        }
        if (hasArg(invocation, "typeSlug")) {
            spec.setTypeSlug(requireString(invocation, "typeSlug"));
        }
        if (hasArg(invocation, "fields")) {
            spec.setFields(stringListArg(invocation, "fields"));
        }
        if (hasArg(invocation, "groups")) {
            spec.setGroups(groupArgs(invocation));
        }
        if (hasArg(invocation, "allowSort")) {
            spec.setAllowSort(optionalBoolean(invocation, "allowSort"));
        }
        if (hasArg(invocation, "defaultSort")) {
            spec.setDefaultSort(optionalString(invocation, "defaultSort"));
        }
        if (hasArg(invocation, "maxLimit")) {
            spec.setMaxLimit(optionalInt(invocation, "maxLimit"));
        }
        if (hasArg(invocation, "enabled")) {
            spec.setEnabled(optionalBoolean(invocation, "enabled"));
        }
        if (hasArg(invocation, "description")) {
            spec.setDescription(optionalString(invocation, "description"));
        }
    }

    private static List<String> stringListArg(McpToolInvocation invocation, String key) {
        var value = invocation.arguments().get(key);
        if (!(value instanceof List<?> items)) {
            throw new McpToolException("INVALID_ARGUMENT", key + " 必须是字符串数组");
        }
        var result = new ArrayList<String>(items.size());
        for (var item : items) {
            if (item == null) {
                continue;
            }
            var text = String.valueOf(item).trim();
            if (!text.isEmpty()) {
                result.add(text);
            }
        }
        return result;
    }

    private static List<GroupDef> groupArgs(McpToolInvocation invocation) {
        var value = invocation.arguments().get("groups");
        if (!(value instanceof List<?> items)) {
            throw new McpToolException("INVALID_ARGUMENT", "groups 必须是数组");
        }
        var groups = new ArrayList<GroupDef>(items.size());
        for (var index = 0; index < items.size(); index += 1) {
            var item = items.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                throw new McpToolException("INVALID_ARGUMENT",
                    "groups[" + index + "] 必须是对象");
            }
            var map = stringKeyed(raw);
            var group = new GroupDef();
            group.setKey(requiredMapString(map, "key", "groups[" + index + "]"));
            group.setTypeSlug(requiredMapString(map, "typeSlug", "groups[" + index + "]"));
            group.setFields(mapStringList(map, "fields", "groups[" + index + "].fields"));
            group.setLimit(mapInt(map, "limit", "groups[" + index + "].limit"));
            group.setDefaultSort(mapString(map, "defaultSort"));
            groups.add(group);
        }
        return groups;
    }

    private static Map<String, Object> endpointProperties(boolean update) {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("path", stringProperty(update
            ? "Current endpoint path used to locate the endpoint."
            : "Endpoint path after /showData/; letters, digits and hyphens."));
        if (update) {
            properties.put("newPath", stringProperty("Optional new endpoint path."));
        }
        properties.put("mode", enumProperty(
            "single returns one type; aggregate returns named groups.",
            List.of("single", "aggregate")));
        properties.put("typeSlug", stringProperty("Type slug for single mode."));
        properties.put("fields", stringArrayProperty(
            "Field whitelist for single mode; extras.<key> entries are allowed."));
        properties.put("groups", groupsProperty());
        properties.put("allowSort", booleanProperty(
            "Whether callers may pass sort=weight.asc or weight.desc."));
        properties.put("defaultSort", enumProperty(
            "Default sort order.", List.of("weight.asc", "weight.desc")));
        properties.put("maxLimit", integerProperty(
            "Maximum limit returned to callers, 1-200.", 1, MAX_LIMIT, null));
        properties.put("enabled", booleanProperty("Whether the endpoint is publicly available."));
        properties.put("description", nullable(stringProperty("Optional endpoint description.")));
        return properties;
    }

    private static Map<String, Object> groupsProperty() {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", "array");
        property.put("description", "Aggregate groups; each key becomes a property in the response. "
            + "At most 6 groups.");
        property.put("maxItems", EndpointWriteService.MAX_GROUPS);
        property.put("items", groupSchema());
        return property;
    }

    private static Map<String, Object> groupSchema() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("key", stringProperty(
            "Response key; lowercase letter first, letters/digits only."));
        properties.put("typeSlug", stringProperty("Type slug returned by this group."));
        properties.put("fields", stringArrayProperty(
            "Field whitelist; extras.<key> entries are allowed."));
        properties.put("limit", integerProperty("Group limit, 1-200.", 1, MAX_LIMIT, null));
        properties.put("defaultSort", enumProperty(
            "Group sort order.", List.of("weight.asc", "weight.desc")));
        return objectSchema(properties, List.of("key", "typeSlug"));
    }

    /* ---------------------------- type fields ---------------------------- */

    private static List<FieldDef> fieldArgs(McpToolInvocation invocation) {
        var value = invocation.arguments().get("fields");
        if (!(value instanceof List<?> items)) {
            throw new McpToolException("INVALID_ARGUMENT", "fields 必须是数组");
        }
        var fields = new ArrayList<FieldDef>(items.size());
        for (var index = 0; index < items.size(); index += 1) {
            var item = items.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                throw new McpToolException("INVALID_ARGUMENT",
                    "fields[" + index + "] 必须是对象");
            }
            fields.add(toFieldDef(raw, index));
        }
        return fields;
    }

    private static FieldDef toFieldDef(Map<?, ?> raw, int index) {
        var map = stringKeyed(raw);
        var field = new FieldDef();
        field.setKey(requiredMapString(map, "key", "fields[" + index + "]"));
        field.setLabel(requiredMapString(map, "label", "fields[" + index + "]"));
        field.setType(requiredMapString(map, "type", "fields[" + index + "]"));
        field.setItemType(mapString(map, "itemType"));
        field.setDefaultValue(mapString(map, "defaultValue"));
        field.setPlaceholder(mapString(map, "placeholder"));
        field.setHelp(mapString(map, "help"));
        field.setListSeparator(mapString(map, "listSeparator"));
        field.setMaxItems(mapInt(map, "maxItems", "fields[" + index + "].maxItems"));
        var order = mapInt(map, "order", "fields[" + index + "].order");
        field.setOrder(order == null ? index : order);
        field.setOptions(mapStringList(map, "options", "fields[" + index + "].options"));
        field.setRefTypeSlug(mapString(map, "refTypeSlug"));
        field.setMultiple(mapBoolean(map, "multiple", "fields[" + index + "].multiple"));
        field.setRefDisplayField(mapString(map, "refDisplayField"));
        return field;
    }

    private static Map<String, Object> stringKeyed(Map<?, ?> raw) {
        var map = new LinkedHashMap<String, Object>();
        raw.forEach((key, value) -> map.put(String.valueOf(key), value));
        return map;
    }

    private static String requiredMapString(Map<String, Object> map, String key,
        String context) {
        var value = map.get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new McpToolException("INVALID_ARGUMENT", context + "." + key + " 不能为空");
        }
        return String.valueOf(value).trim();
    }

    private static String mapString(Map<String, Object> map, String key) {
        var value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Integer mapInt(Map<String, Object> map, String key, String context) {
        var value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException error) {
            throw new McpToolException("INVALID_ARGUMENT", context + " 必须是整数");
        }
    }

    private static Boolean mapBoolean(Map<String, Object> map, String key, String context) {
        var value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        var text = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        throw new McpToolException("INVALID_ARGUMENT", context + " 必须是 true 或 false");
    }

    private static List<String> mapStringList(Map<String, Object> map, String key,
        String context) {
        var value = map.get(key);
        if (value == null) {
            return null;
        }
        var result = new ArrayList<String>();
        if (value instanceof Iterable<?> items) {
            items.forEach(item -> {
                var text = String.valueOf(item).trim();
                if (!text.isEmpty()) {
                    result.add(text);
                }
            });
            return result;
        }
        if (value instanceof String text) {
            for (var item : text.split("[,\\n]")) {
                var trimmed = item.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
            return result;
        }
        throw new McpToolException("INVALID_ARGUMENT", context + " 必须是字符串数组");
    }
}