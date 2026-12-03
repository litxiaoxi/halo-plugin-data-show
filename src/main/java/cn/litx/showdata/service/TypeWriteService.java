package cn.litx.showdata.service;

import cn.litx.showdata.extension.FieldDef;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.util.FieldTypes;
import cn.litx.showdata.util.FieldValues;
import cn.litx.showdata.util.ListCodec;
import cn.litx.showdata.util.Names;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Validating write path for {@link ShowType}.
 *
 * <p>Both the console endpoint and MCP tools go through this service so field
 * keys, slug uniqueness, reference targets and delete/slug-rename protection
 * cannot diverge between calling surfaces.</p>
 */
@Component
@RequiredArgsConstructor
public class TypeWriteService {

    private static final Set<String> RESERVED_KEYS = Set.of(
        "name", "total", "weight", "fields", "extras", "groups", "mode", "path", "type");

    private final ReactiveExtensionClient client;
    private final TypeService typeService;
    private final RecordService recordService;
    private final ReferenceService referenceService;

    public Mono<ShowType> create(ShowType type) {
        if (type == null || type.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (type.getMetadata() == null) {
            type.setMetadata(new Metadata());
        }
        return ensureMetadataName(type)
            .flatMap(ignored -> validate(type, null))
            .flatMap(client::create);
    }

    public Mono<ShowType> update(String name, ShowType type) {
        if (type == null || type.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (type.getMetadata() == null) {
            type.setMetadata(new Metadata());
        }
        type.getMetadata().setName(name);
        return client.fetch(ShowType.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "type_not_found", "类型不存在", Map.of("name", name))))
            .flatMap(old -> validate(type, old))
            .flatMap(client::update);
    }

    public Mono<Void> delete(String name) {
        return client.fetch(ShowType.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "type_not_found", "类型不存在", Map.of("name", name))))
            .flatMap(type -> blockers(type.getSpec().getSlug())
                .flatMap(blockers -> {
                    if (blockers.any()) {
                        return Mono.error(ApiException.resourceInUse(
                            "类型仍被引用，无法删除", blockers.toMap()));
                    }
                    return client.delete(type).then();
                }));
    }

    /**
     * Avoids a collision with an old internal name that a slug rename left behind.
     * The slug itself is checked separately by {@link #checkSlug}.
     */
    private Mono<ShowType> ensureMetadataName(ShowType type) {
        var name = type.getMetadata().getName();
        if (name != null && !name.isBlank()) {
            return Mono.just(type);
        }
        var base = Names.typeName(type.getSpec().getSlug());
        return typeService.listAll()
            .map(existing -> existing.getMetadata().getName())
            .collectList()
            .doOnNext(used -> {
                var candidate = base;
                var suffix = 2;
                while (used.contains(candidate)) {
                    candidate = base + "-" + suffix;
                    suffix += 1;
                }
                type.getMetadata().setName(candidate);
            })
            .thenReturn(type);
    }

    private Mono<ShowType> validate(ShowType type, ShowType old) {
        normalizeGroup(type);
        try {
            validateSync(type);
        } catch (ApiException error) {
            return Mono.error(error);
        }
        return validateReferenceTargets(type)
            .then(checkSlug(type, old))
            .then(checkListSeparatorLock(type, old))
            .then(checkFieldKeyLock(type, old))
            .thenReturn(type);
    }

    private void validateSync(ShowType type) {
        var spec = type.getSpec();
        var slug = spec.getSlug();
        if (slug == null || !slug.matches("^[a-z][a-z0-9-]*$")) {
            throw ApiException.validation("slug 需以小写字母开头，只含小写字母、数字和短横线",
                Map.of("slug", slug == null ? "" : slug));
        }
        if (slug.length() > 32) {
            throw ApiException.validation("slug 最多 32 个字符", Map.of("slug", slug));
        }
        var displayName = spec.getDisplayName();
        if (displayName == null || displayName.isBlank()) {
            throw ApiException.validation("显示名不能为空", null);
        }
        if (displayName.length() > 60) {
            throw ApiException.validation("显示名最多 60 个字符",
                Map.of("displayName", displayName));
        }
        if (spec.getDescription() != null && spec.getDescription().length() > 200) {
            throw ApiException.validation("说明最多 200 个字符", null);
        }
        if (spec.getGroup() != null && spec.getGroup().length() > 40) {
            throw ApiException.validation("分组最多 40 个字符",
                Map.of("group", spec.getGroup()));
        }
        var maxRecords = spec.getMaxRecords();
        if (maxRecords != null && (maxRecords < 1 || maxRecords > 1000)) {
            // null means unlimited; a configured limit must be meaningful.
            throw ApiException.validation("最多条目数需在 1–1000 之间",
                Map.of("maxRecords", maxRecords));
        }

        var fields = spec.getFields() == null ? List.<FieldDef>of() : spec.getFields();
        if (fields.size() > 200) {
            throw ApiException.validation("一个类型最多 200 个字段", null);
        }
        var keys = new HashSet<String>();
        for (var field : fields) {
            var key = field.getKey();
            if (key == null || !key.matches("^[a-z][a-zA-Z0-9_]*$")) {
                throw ApiException.validation("字段 key 不合法",
                    Map.of("key", key == null ? "" : key));
            }
            if (key.length() > 40) {
                throw ApiException.validation("字段 key 最多 40 个字符",
                    Map.of("key", key));
            }
            if (RESERVED_KEYS.contains(key)) {
                throw ApiException.validation("字段 key 使用了保留字",
                    Map.of("key", key));
            }
            if (!keys.add(key)) {
                throw ApiException.validation("字段 key 重复", Map.of("key", key));
            }
            if (field.getLabel() == null || field.getLabel().isBlank()) {
                throw ApiException.validation("字段显示名不能为空", Map.of("key", key));
            }
            if (field.getLabel().length() > 60) {
                throw ApiException.validation("字段显示名最多 60 个字符",
                    Map.of("key", key));
            }
            if (!FieldTypes.supports(field.getType())) {
                throw ApiException.validation("字段类型不受支持",
                    Map.of("key", key, "type", field.getType() == null ? "" : field.getType()));
            }
            normalizeItemType(field);
            if ("reference".equals(field.getType())
                && (field.getRefTypeSlug() == null || field.getRefTypeSlug().isBlank())) {
                throw ApiException.validation("引用字段缺少目标类型",
                    Map.of("key", key));
            }
            validateFieldConfig(field);
        }
    }

    /**
     * Trims the console grouping label and turns an all-blank value into null so
     * "clear the group" has a single representation.
     */
    private void normalizeGroup(ShowType type) {
        var group = type.getSpec().getGroup();
        if (group == null) {
            return;
        }
        var trimmed = group.trim();
        type.getSpec().setGroup(trimmed.isEmpty() ? null : trimmed);
    }

    /**
     * {@code itemType} only applies to {@code list}. Legacy {@code list_image}
     * always means image, so a conflicting value is rejected and any stored value
     * is cleared. Non-list fields silently drop it so older clients keep working.
     */
    private void normalizeItemType(FieldDef field) {
        var key = field.getKey();
        var type = field.getType();
        if ("list_image".equals(type)) {
            if (field.getItemType() != null && !field.getItemType().isBlank()
                && !"image".equals(field.getItemType())) {
                throw ApiException.validation("list_image 的元素类型只能是 image",
                    Map.of("key", key, "itemType", field.getItemType()));
            }
            field.setItemType(null);
            return;
        }
        if ("list".equals(type)) {
            if (field.getItemType() != null && field.getItemType().isBlank()) {
                field.setItemType(null);
            } else if (field.getItemType() != null
                && !FieldTypes.supportsItemType(field.getItemType())) {
                throw ApiException.validation("列表元素类型不受支持",
                    Map.of("key", key, "itemType", field.getItemType()));
            }
            return;
        }
        field.setItemType(null);
    }

    /**
     * Rejects field configurations that would make every record write fail later
     * (for example {@code maxItems=0} or a non-numeric default on a number field).
     */
    private void validateFieldConfig(FieldDef field) {
        var key = field.getKey();
        var type = field.getType();

        var maxItems = field.getMaxItems();
        if (maxItems != null && maxItems < 1) {
            throw ApiException.validation("maxItems 必须大于 0",
                Map.of("key", key, "maxItems", maxItems));
        }

        var options = field.getOptions();
        var itemType = FieldTypes.itemTypeOf(type, field.getItemType());
        var usesSelect = "select".equals(type) || "select".equals(itemType);
        if (usesSelect && options != null) {
            var seen = new HashSet<String>();
            for (var option : options) {
                if (option == null || option.isBlank()) {
                    throw ApiException.validation("select 选项不能为空",
                        Map.of("key", key));
                }
                if (!seen.add(option)) {
                    throw ApiException.validation("select 选项重复",
                        Map.of("key", key, "option", option));
                }
            }
        }

        var defaultValue = field.getDefaultValue();
        if (defaultValue == null || defaultValue.isBlank()) {
            return;
        }
        if (FieldTypes.isListType(type)) {
            var max = maxItems == null ? 20 : maxItems;
            var items = ListCodec.decode(defaultValue, field.getListSeparator());
            if (items.size() > max) {
                throw ApiException.validation("列表默认值超过 maxItems",
                    Map.of("key", key, "items", items.size(), "maxItems", max));
            }
            for (var index = 0; index < items.size(); index += 1) {
                var reason = FieldValues.check(itemType, items.get(index), options);
                if (reason != null) {
                    throw ApiException.validation(
                        "列表默认值第 " + (index + 1) + " 项" + reason,
                        Map.of("key", key, "defaultValue", defaultValue, "reason", reason));
                }
            }
            return;
        }
        switch (type) {
            case "number" -> {
                try {
                    new BigDecimal(defaultValue.trim());
                } catch (NumberFormatException e) {
                    throw ApiException.validation("number 字段的默认值必须是数字",
                        Map.of("key", key, "defaultValue", defaultValue));
                }
            }
            case "date" -> {
                try {
                    LocalDate.parse(defaultValue.trim());
                } catch (DateTimeParseException e) {
                    throw ApiException.validation("date 字段的默认值必须是 yyyy-MM-dd",
                        Map.of("key", key, "defaultValue", defaultValue));
                }
            }
            case "boolean" -> {
                if (!"true".equalsIgnoreCase(defaultValue.trim())
                    && !"false".equalsIgnoreCase(defaultValue.trim())) {
                    throw ApiException.validation("boolean 字段的默认值必须是 true 或 false",
                        Map.of("key", key, "defaultValue", defaultValue));
                }
            }
            case "select" -> {
                if (options != null && !options.isEmpty() && !options.contains(defaultValue)) {
                    throw ApiException.validation("select 字段的默认值必须在 options 中",
                        Map.of("key", key, "defaultValue", defaultValue));
                }
            }
            default -> {
                // Other types have no format constraint on the default value.
            }
        }
    }

    private Mono<Void> validateReferenceTargets(ShowType type) {
        if (type.getSpec().getFields() == null) {
            return Mono.empty();
        }
        return Flux.fromIterable(type.getSpec().getFields())
            .filter(field -> "reference".equals(field.getType()))
            // Self references are created together with the type; do not require
            // the type to exist yet.
            .filter(field -> !type.getSpec().getSlug().equals(field.getRefTypeSlug()))
            .concatMap(field -> typeService.findAny(field.getRefTypeSlug())
                .switchIfEmpty(Mono.error(ApiException.validation("引用的类型不存在",
                    Map.of("key", field.getKey(), "refTypeSlug", field.getRefTypeSlug())))))
            .then();
    }

    private Mono<ShowType> checkSlug(ShowType type, ShowType old) {
        var slug = type.getSpec().getSlug();
        return typeService.findAny(slug)
            .flatMap(existing -> {
                if (old == null
                    || !existing.getMetadata().getName().equals(old.getMetadata().getName())) {
                    return Mono.error(ApiException.duplicate("spec.slug", slug));
                }
                return Mono.just(existing);
            })
            .switchIfEmpty(Mono.just(type))
            .flatMap(existing -> {
                if (old == null || old.getSpec().getSlug().equals(slug)) {
                    return Mono.just(type);
                }
                // Self references are not counted as external blockers, so the new
                // field list must move them to the new slug explicitly.
                validateSelfReferences(type, old.getSpec().getSlug());
                // Slug is the record/reference join key: block the rename while the
                // old slug is still in use.
                return blockers(old.getSpec().getSlug()).flatMap(blockers -> {
                    if (blockers.any()) {
                        return Mono.error(ApiException.resourceInUse(
                            "类型仍被引用，不能修改 slug", blockers.toMap()));
                    }
                    return Mono.just(type);
                });
            });
    }

    /**
     * The separator is part of the on-disk list format. Changing it would make
     * existing values decode differently (e.g. {@code a|b} becomes one item),
     * so it is locked once the type has records. New fields stay editable.
     */
    private Mono<Void> checkListSeparatorLock(ShowType type, ShowType old) {
        if (old == null || old.getSpec() == null
            || !Objects.equals(old.getSpec().getSlug(), type.getSpec().getSlug())) {
            return Mono.empty();
        }
        var oldFields = old.getSpec().getFields();
        if (oldFields == null || oldFields.isEmpty()) {
            return Mono.empty();
        }
        var oldByKey = new HashMap<String, FieldDef>();
        for (var field : oldFields) {
            if (field.getKey() != null) {
                oldByKey.put(field.getKey(), field);
            }
        }
        var newFields = type.getSpec().getFields() == null
            ? List.<FieldDef>of() : type.getSpec().getFields();
        FieldDef changed = null;
        for (var field : newFields) {
            var previous = oldByKey.get(field.getKey());
            if (previous == null || !usesListSeparator(previous)
                || !usesListSeparator(field)) {
                continue;
            }
            if (!ListCodec.separator(previous.getListSeparator())
                .equals(ListCodec.separator(field.getListSeparator()))) {
                changed = field;
                break;
            }
        }
        if (changed == null) {
            return Mono.empty();
        }
        var key = changed.getKey();
        return recordService.countByType(old.getSpec().getSlug())
            .flatMap(count -> count == 0
                ? Mono.empty()
                : Mono.error(ApiException.validation(
                    "该类型已有记录，列表分隔符不能修改",
                    Map.of("key", key, "records", count))));
    }

    private static boolean usesListSeparator(FieldDef field) {
        return FieldTypes.isListType(field.getType())
            || ("reference".equals(field.getType())
                && Boolean.TRUE.equals(field.getMultiple()));
    }

    /**
     * The console disables key edits for saved fields once records exist. A full
     * field-list replacement cannot distinguish a rename from delete+add, so a
     * new key appearing in the slot (same order and label) of a removed key is
     * treated as a rename and rejected while records exist.
     */
    private Mono<Void> checkFieldKeyLock(ShowType type, ShowType old) {
        if (old == null || old.getSpec() == null
            || !Objects.equals(old.getSpec().getSlug(), type.getSpec().getSlug())) {
            return Mono.empty();
        }
        var oldFields = old.getSpec().getFields();
        if (oldFields == null || oldFields.isEmpty()) {
            return Mono.empty();
        }
        var newFields = type.getSpec().getFields() == null
            ? List.<FieldDef>of() : type.getSpec().getFields();

        var oldKeys = new HashSet<String>();
        var oldOrders = new HashMap<String, Integer>();
        for (var index = 0; index < oldFields.size(); index += 1) {
            var field = oldFields.get(index);
            if (field.getKey() != null) {
                oldKeys.add(field.getKey());
                oldOrders.put(field.getKey(), orderOf(field, index));
            }
        }

        var addedByOrder = new HashMap<Integer, FieldDef>();
        var newKeys = new HashSet<String>();
        for (var index = 0; index < newFields.size(); index += 1) {
            var field = newFields.get(index);
            if (field.getKey() == null) {
                continue;
            }
            newKeys.add(field.getKey());
            if (!oldKeys.contains(field.getKey())) {
                addedByOrder.putIfAbsent(orderOf(field, index), field);
            }
        }
        if (addedByOrder.isEmpty()) {
            return Mono.empty();
        }

        var missing = new ArrayList<FieldDef>();
        for (var field : oldFields) {
            if (field.getKey() != null && !newKeys.contains(field.getKey())) {
                missing.add(field);
            }
        }
        if (missing.isEmpty()) {
            return Mono.empty();
        }

        return recordService.countByType(old.getSpec().getSlug())
            .flatMap(count -> {
                if (count == 0) {
                    return Mono.empty();
                }
                for (var removed : missing) {
                    var order = oldOrders.get(removed.getKey());
                    var replacement = order == null ? null : addedByOrder.get(order);
                    if (replacement != null
                        && Objects.equals(labelOf(removed), labelOf(replacement))) {
                        return Mono.error(ApiException.validation(
                            "该类型已有记录，字段 key 不能修改",
                            Map.of("key", removed.getKey(),
                                "newKey", replacement.getKey(),
                                "records", count)));
                    }
                }
                return Mono.empty();
            });
    }

    private void validateSelfReferences(ShowType type, String oldSlug) {
        var fields = type.getSpec().getFields();
        if (fields == null) {
            return;
        }
        for (var field : fields) {
            if ("reference".equals(field.getType())
                && oldSlug.equals(field.getRefTypeSlug())) {
                throw ApiException.validation(
                    "修改 slug 时，指向自身的引用字段必须同步修改 refTypeSlug",
                    Map.of("key", field.getKey(), "refTypeSlug", oldSlug));
            }
        }
    }

    private static int orderOf(FieldDef field, int index) {
        return field.getOrder() == null ? index : field.getOrder();
    }

    private static String labelOf(FieldDef field) {
        return field.getLabel() == null ? "" : field.getLabel().trim();
    }

    private Mono<Blockers> blockers(String typeSlug) {
        return Mono.zip(
            recordService.countByType(typeSlug),
            referenceService.countEndpointReferences(typeSlug),
            referenceService.countFieldReferences(typeSlug))
            .map(tuple -> new Blockers(tuple.getT1(), tuple.getT2(), tuple.getT3()));
    }

    private record Blockers(long records, long endpoints, long fields) {
        boolean any() {
            return records > 0 || endpoints > 0 || fields > 0;
        }

        Map<String, Object> toMap() {
            return Map.of("records", records, "endpoints", endpoints, "fields", fields);
        }
    }
}