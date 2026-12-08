package cn.litx.showdata.service;

import cn.litx.showdata.extension.FieldDef;
import cn.litx.showdata.extension.GroupDef;
import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.util.FieldTypes;
import cn.litx.showdata.util.ListCodec;
import cn.litx.showdata.util.Sorts;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Builds the public response for single and aggregate endpoints.
 *
 * <p>Output rules:
 * <ul>
 *   <li>only fields defined by the current ShowType are emitted (deleted fields never leak)</li>
 *   <li>{@code list} / {@code list_image} / multiple references are arrays;
 *       list items follow the field's item type (number/boolean become native values)</li>
 *   <li>{@code extras} is emitted only when the whitelist contains {@code extras.<key>}</li>
 *   <li>{@code expand} replaces reference ids with {@code {name, fields}} (one level, max 3 fields)</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class ResponseAssembler {

    private final RecordService recordService;
    private final TypeService typeService;

    public Mono<Map<String, Object>> assemble(ShowEndpoint endpoint,
        MultiValueMap<String, String> params) {
        return "aggregate".equals(endpoint.getSpec().getMode())
            ? assembleAggregate(endpoint, params)
            : assembleSingle(endpoint, params);
    }

    private Mono<Map<String, Object>> assembleSingle(ShowEndpoint endpoint,
        MultiValueMap<String, String> params) {
        var typeSlug = endpoint.getSpec().getTypeSlug();
        if (typeSlug == null || typeSlug.isBlank()) {
            return Mono.error(ApiException.typeNotFound(typeSlug));
        }
        var maxLimit = maxLimit(endpoint);
        var limit = clamp(parseInt(params.getFirst("limit"), maxLimit), 1, maxLimit);
        var offset = Math.max(parseInt(params.getFirst("offset"), 0), 0);
        var sort = Sorts.publicSort(
            !Boolean.FALSE.equals(endpoint.getSpec().getAllowSort()),
            params.getFirst("sort"),
            endpoint.getSpec().getDefaultSort());
        var expandNames = expandNames(params);

        return typeService.find(typeSlug)
            .switchIfEmpty(Mono.error(ApiException.typeNotFound(typeSlug)))
            .flatMap(type -> recordService.listPublicPage(typeSlug, limit, offset, sort)
                .flatMap(page -> expandItems(type, page.items(), endpoint.getSpec().getFields(),
                    expandNames)
                    .map(items -> {
                        var body = new LinkedHashMap<String, Object>();
                        body.put("path", endpoint.getSpec().getPath());
                        body.put("mode", "single");
                        body.put("type", typeSlug);
                        body.put("total", page.total());
                        body.put("items", items);
                        return (Map<String, Object>) body;
                    })));
    }

    private Mono<Map<String, Object>> assembleAggregate(ShowEndpoint endpoint,
        MultiValueMap<String, String> params) {
        var groups = endpoint.getSpec().getGroups();
        if (groups == null || groups.isEmpty()) {
            return Mono.error(ApiException.validation("aggregate 接口至少需要一个分组", null));
        }
        if (groups.size() > EndpointWriteService.MAX_GROUPS) {
            return Mono.error(ApiException.validation(
                "aggregate 接口最多 " + EndpointWriteService.MAX_GROUPS + " 个分组",
                Map.of("groups", groups.size(), "max", EndpointWriteService.MAX_GROUPS)));
        }
        var keys = new HashSet<String>();
        for (var group : groups) {
            var key = groupKey(group);
            if (key == null || key.isBlank()) {
                return Mono.error(ApiException.validation("分组 key 不能为空", null));
            }
            if (!keys.add(key)) {
                // Do not silently drop one of the groups in collectMap.
                return Mono.error(ApiException.validation("分组 key 重复",
                    Map.of("key", key)));
            }
        }
        var maxLimit = maxLimit(endpoint);
        var expandNames = expandNames(params);

        return Flux.fromIterable(groups)
            .concatMap(group -> assembleGroup(endpoint, group, params, maxLimit, expandNames)
                .map(groupBody -> Map.entry(groupKey(group), groupBody)))
            .collectMap(Map.Entry::getKey, Map.Entry::getValue, LinkedHashMap::new)
            .map(result -> {
                var body = new LinkedHashMap<String, Object>();
                body.put("path", endpoint.getSpec().getPath());
                body.put("mode", "aggregate");
                body.put("groups", result);
                return (Map<String, Object>) body;
            });
    }

    private Mono<Map<String, Object>> assembleGroup(ShowEndpoint endpoint, GroupDef group,
        MultiValueMap<String, String> params, int maxLimit, List<String> expandNames) {
        var key = groupKey(group);
        var typeSlug = group.getTypeSlug();
        if (typeSlug == null || typeSlug.isBlank()) {
            return Mono.error(ApiException.typeNotFound(typeSlug));
        }

        var groupLimit = group.getLimit() == null ? 100 : clamp(group.getLimit(), 1, 200);
        var effectiveMax = Math.min(groupLimit, maxLimit);
        var requestedLimit = parseInt(params.getFirst("groups." + key + ".limit"), -1);
        var limit = requestedLimit > 0 ? clamp(requestedLimit, 1, effectiveMax) : effectiveMax;
        var offset = Math.max(parseInt(params.getFirst("groups." + key + ".offset"), 0), 0);
        var defaultSort = group.getDefaultSort() != null
            ? group.getDefaultSort() : endpoint.getSpec().getDefaultSort();
        // Group-level sort wins, then the global sort (same contract as single endpoints),
        // then the configured default. allowSort=false keeps callers on the default.
        var requestedSort = params.getFirst("groups." + key + ".sort");
        if (requestedSort == null || requestedSort.isBlank()) {
            requestedSort = params.getFirst("sort");
        }
        var allowSort = !Boolean.FALSE.equals(endpoint.getSpec().getAllowSort());
        var sort = Sorts.publicSort(allowSort, requestedSort, defaultSort);

        return typeService.find(typeSlug)
            .switchIfEmpty(Mono.error(ApiException.typeNotFound(typeSlug)))
            .flatMap(type -> recordService.listPublicPage(typeSlug, limit, offset, sort)
                .flatMap(page -> expandItems(type, page.items(), group.getFields(), expandNames)
                    .map(items -> {
                        var body = new LinkedHashMap<String, Object>();
                        body.put("type", typeSlug);
                        body.put("total", page.total());
                        body.put("items", items);
                        return (Map<String, Object>) body;
                    })));
    }

    private Mono<List<Map<String, Object>>> expandItems(ShowType type, List<ShowRecord> records,
        List<String> whitelist, List<String> expandNames) {
        var items = records.stream()
            .map(record -> flatten(record, type, whitelist))
            .toList();
        var fields = expandFields(type, expandNames);
        if (fields.isEmpty() || items.isEmpty()) {
            return Mono.just(items);
        }

        return Flux.fromIterable(fields)
            .concatMap(field -> loadExpandMap(field, referencedNames(items, field))
                .map(map -> Map.entry(field.getKey(), map)))
            .collectMap(Map.Entry::getKey, Map.Entry::getValue)
            .map(expandMaps -> {
                applyExpand(items, fields, expandMaps);
                return items;
            });
    }

    @SuppressWarnings("unchecked")
    private List<String> referencedNames(List<Map<String, Object>> items, FieldDef field) {
        var names = new java.util.LinkedHashSet<String>();
        for (var item : items) {
            var values = (Map<String, Object>) item.get("fields");
            if (values == null) {
                continue;
            }
            var raw = values.get(field.getKey());
            if (raw == null) {
                continue;
            }
            if (Boolean.TRUE.equals(field.getMultiple())) {
                if (raw instanceof List<?> list) {
                    list.stream()
                        .map(String::valueOf)
                        .filter(name -> !name.isBlank())
                        .forEach(names::add);
                } else {
                    names.addAll(ListCodec.decode(String.valueOf(raw),
                        field.getListSeparator()));
                }
            } else {
                var name = String.valueOf(raw);
                if (!name.isBlank()) {
                    names.add(name);
                }
            }
        }
        return List.copyOf(names);
    }

    private List<FieldDef> expandFields(ShowType type, List<String> expandNames) {
        if (expandNames.isEmpty() || type.getSpec().getFields() == null) {
            return List.of();
        }
        var byKey = type.getSpec().getFields().stream()
            .collect(Collectors.toMap(FieldDef::getKey, field -> field, (a, b) -> a));
        return expandNames.stream()
            .map(byKey::get)
            .filter(field -> field != null
                && "reference".equals(field.getType())
                && field.getRefTypeSlug() != null
                && !field.getRefTypeSlug().isBlank())
            .distinct()
            .limit(3)
            .toList();
    }

    private Mono<Map<String, Map<String, Object>>> loadExpandMap(FieldDef field,
        List<String> names) {
        if (names.isEmpty()) {
            return Mono.just(Map.of());
        }
        return typeService.find(field.getRefTypeSlug())
            .flatMap(targetType -> recordService.fetchAll(names)
                .filter(record -> field.getRefTypeSlug()
                    .equals(record.getSpec().getTypeSlug()))
                .filter(record -> !Boolean.FALSE.equals(record.getSpec().getEnabled()))
                .collectMap(record -> record.getMetadata().getName(),
                    record -> expandObject(record, targetType)))
            .defaultIfEmpty(Map.<String, Map<String, Object>>of());
    }

    private Map<String, Object> expandObject(ShowRecord record, ShowType targetType) {
        var object = new LinkedHashMap<String, Object>();
        object.put("name", record.getMetadata().getName());
        object.put("fields", flattenFields(targetType, record.getSpec().getData(), null));
        return object;
    }

    @SuppressWarnings("unchecked")
    private void applyExpand(List<Map<String, Object>> items, List<FieldDef> fields,
        Map<String, Map<String, Map<String, Object>>> expandMaps) {
        for (var item : items) {
            var values = (Map<String, Object>) item.get("fields");
            for (var field : fields) {
                var map = expandMaps.get(field.getKey());
                if (map == null) {
                    continue;
                }
                var raw = values.get(field.getKey());
                if (raw == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(field.getMultiple())) {
                    var names = raw instanceof List<?> list
                        ? list.stream().map(String::valueOf).toList()
                        : ListCodec.decode(String.valueOf(raw), field.getListSeparator());
                    var expanded = new ArrayList<>(names.size());
                    names.forEach(name -> expanded.add(map.get(name)));
                    values.put(field.getKey(), expanded);
                } else {
                    values.put(field.getKey(), map.get(String.valueOf(raw)));
                }
            }
        }
    }

    private Map<String, Object> flatten(ShowRecord record, ShowType type,
        List<String> whitelist) {
        var data = record.getSpec().getData() == null
            ? Map.<String, String>of() : record.getSpec().getData();
        var whitelistSet = whitelist == null || whitelist.isEmpty()
            ? null : Set.copyOf(whitelist);
        var fields = flattenFields(type, data, whitelistSet);

        if (whitelistSet != null) {
            var extrasKeys = whitelistSet.stream()
                .filter(key -> key.startsWith("extras."))
                .map(key -> key.substring("extras.".length()))
                .toList();
            if (!extrasKeys.isEmpty()) {
                var extras = record.getSpec().getExtras() == null
                    ? Map.<String, String>of() : record.getSpec().getExtras();
                var picked = new LinkedHashMap<String, String>();
                extrasKeys.forEach(key -> {
                    var value = extras.get(key);
                    if (value != null) {
                        picked.put(key, value);
                    }
                });
                if (!picked.isEmpty()) {
                    fields.put("extras", picked);
                }
            }
        }

        var item = new LinkedHashMap<String, Object>();
        item.put("name", record.getMetadata().getName());
        item.put("weight", record.getSpec().getWeight() == null
            ? 100 : record.getSpec().getWeight());
        item.put("fields", fields);
        return item;
    }

    private Map<String, Object> flattenFields(ShowType type, Map<String, String> data,
        Set<String> whitelist) {
        var result = new LinkedHashMap<String, Object>();
        if (type.getSpec().getFields() == null) {
            return result;
        }
        for (var field : type.getSpec().getFields()) {
            if (whitelist != null && !whitelist.contains(field.getKey())) {
                continue;
            }
            // Defensive: a type written around the console validator may contain
            // duplicate keys. Keep the first definition, matching RecordValidator.
            if (result.containsKey(field.getKey())) {
                continue;
            }
            var raw = data.get(field.getKey());
            if (raw == null) {
                continue;
            }
            result.put(field.getKey(), convertValue(field, raw));
        }
        return result;
    }

    private Object convertValue(FieldDef field, String raw) {
        var separator = ListCodec.separator(field.getListSeparator());
        return switch (field.getType() == null ? "text" : field.getType()) {
            case "list", "list_image" -> ListCodec.decodeTyped(raw, separator,
                FieldTypes.itemTypeOf(field.getType(), field.getItemType()));
            case "reference" -> Boolean.TRUE.equals(field.getMultiple())
                ? ListCodec.decode(raw, separator) : raw;
            default -> raw;
        };
    }

    private List<String> expandNames(MultiValueMap<String, String> params) {
        var raw = params.getFirst("expand");
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(raw.split(","))
            .map(String::trim)
            .filter(name -> !name.isEmpty())
            .distinct()
            .toList();
    }

    private int maxLimit(ShowEndpoint endpoint) {
        var value = endpoint.getSpec().getMaxLimit();
        return value == null ? 100 : clamp(value, 1, 200);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String groupKey(GroupDef group) {
        return group.getKey() == null || group.getKey().isBlank()
            ? group.getTypeSlug() : group.getKey();
    }
}