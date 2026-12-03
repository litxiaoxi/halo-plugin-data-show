package cn.litx.showdata.service;

import cn.litx.showdata.extension.FieldDef;
import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.util.FieldTypes;
import cn.litx.showdata.util.FieldValues;
import cn.litx.showdata.util.ListCodec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Business validation for record writes.
 *
 * <p>"空值合法，错值不合法": empty values are allowed; format errors are not.
 * The console submits all values as strings, matching {@code Map<String,String>}.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecordValidator {

    private final TypeService typeService;
    private final ReferenceService referenceService;
    private final RecordService recordService;

    public Mono<ShowRecord> validate(ShowRecord record, ShowRecord oldRecord) {
        if (record == null || record.getSpec() == null) {
            return Mono.error(ApiException.validation("请求体缺少 spec", null));
        }
        var typeSlug = record.getSpec().getTypeSlug();
        if (typeSlug == null || typeSlug.isBlank()) {
            return Mono.error(ApiException.validation("typeSlug 不能为空", null));
        }
        return typeService.findAny(typeSlug)
            .switchIfEmpty(Mono.error(ApiException.validation("类型不存在",
                Map.of("typeSlug", typeSlug))))
            .flatMap(type -> checkRecordLimit(type, oldRecord)
                .then(Mono.defer(() -> {
                    try {
                        validateSync(record, oldRecord, type);
                    } catch (ApiException e) {
                        return Mono.<ShowRecord>error(e);
                    }
                    return validateReferences(type, record.getSpec().getData(),
                        oldRecord == null || oldRecord.getSpec() == null
                            ? Map.of() : oldRecord.getSpec().getData())
                        .thenReturn(record);
                })));
    }

    /**
     * Enforces {@code ShowType.spec.maxRecords} on create only. Updates are never
     * blocked: lowering the limit keeps existing records intact.
     */
    private Mono<Void> checkRecordLimit(ShowType type, ShowRecord oldRecord) {
        if (oldRecord != null) {
            return Mono.empty();
        }
        var maxRecords = type.getSpec().getMaxRecords();
        if (maxRecords == null || maxRecords < 1) {
            return Mono.empty();
        }
        return recordService.countByType(type.getSpec().getSlug())
            .flatMap(count -> count >= maxRecords
                ? Mono.error(ApiException.recordLimitReached(count, maxRecords))
                : Mono.empty());
    }

    private void validateSync(ShowRecord record, ShowRecord oldRecord, ShowType type) {
        var spec = record.getSpec();
        var fields = type.getSpec().getFields() == null ? List.<FieldDef>of()
            : type.getSpec().getFields();

        var data = spec.getData() == null ? new LinkedHashMap<String, String>()
            : new LinkedHashMap<>(spec.getData());
        // The console type editor rejects duplicate keys. If a type with duplicate
        // keys was written through the standard API by a super admin, keep the
        // first definition instead of making every record write fail.
        var fieldByKey = new LinkedHashMap<String, FieldDef>();
        for (var field : fields) {
            if (fieldByKey.putIfAbsent(field.getKey(), field) != null) {
                log.warn("ShowType {} has duplicate field key '{}'; first definition wins",
                    type.getSpec().getSlug(), field.getKey());
            }
        }

        // Defaults are written into the data on create, not just shown in the form.
        // Only a missing key triggers the default: an explicit empty string means
        // the caller cleared a prefilled default and wants to keep it empty.
        if (oldRecord == null) {
            for (var field : fields) {
                if (data.get(field.getKey()) == null && field.getDefaultValue() != null) {
                    data.put(field.getKey(), field.getDefaultValue());
                }
            }
        }

        var oldData = oldRecord == null || oldRecord.getSpec() == null
            || oldRecord.getSpec().getData() == null
            ? Map.<String, String>of() : oldRecord.getSpec().getData();

        for (var entry : data.entrySet()) {
            var key = entry.getKey();
            var field = fieldByKey.get(key);
            if (field == null) {
                // A key left behind by a deleted field is allowed on update only.
                if (!oldData.containsKey(key)) {
                    throw ApiException.validation("未知字段",
                        Map.of("key", key));
                }
                continue;
            }
            // An unchanged value was accepted under the definition that existed
            // when it was written. Re-validating it after an option/itemType
            // change would make existing records impossible to toggle or edit.
            if (oldRecord != null && Objects.equals(entry.getValue(), oldData.get(key))) {
                continue;
            }
            validateField(field, entry.getValue());
        }

        if (spec.getExtras() != null) {
            if (spec.getExtras().size() > 50) {
                throw ApiException.validation("extras 最多 50 项", null);
            }
            for (var entry : spec.getExtras().entrySet()) {
                if (entry.getKey().startsWith("_")) {
                    throw ApiException.validation("extras key 不能以 _ 开头",
                        Map.of("key", entry.getKey()));
                }
                if (data.containsKey(entry.getKey())) {
                    throw ApiException.validation("extras 与 data 的 key 不能重名",
                        Map.of("key", entry.getKey()));
                }
            }
        }

        spec.setData(data);
        if (spec.getWeight() == null) {
            spec.setWeight(100);
        }
        if (spec.getEnabled() == null) {
            spec.setEnabled(true);
        }
    }

    private void validateField(FieldDef field, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        var type = field.getType();
        if (type == null) {
            return;
        }
        if (FieldTypes.isListType(type)) {
            var items = ListCodec.decode(value, field.getListSeparator());
            var max = field.getMaxItems() == null ? 20 : field.getMaxItems();
            if (items.size() > max) {
                throw fieldError(field, value, "最多 " + max + " 项");
            }
            var itemType = FieldTypes.itemTypeOf(type, field.getItemType());
            for (var index = 0; index < items.size(); index += 1) {
                var reason = FieldValues.check(itemType, items.get(index), field.getOptions());
                if (reason != null) {
                    throw fieldError(field, items.get(index),
                        "第 " + (index + 1) + " 项" + reason);
                }
            }
            return;
        }
        if ("reference".equals(type)) {
            if (field.getRefTypeSlug() == null || field.getRefTypeSlug().isBlank()) {
                throw fieldError(field, value, "引用字段缺少目标类型");
            }
            return;
        }
        var reason = FieldValues.check(type, value, field.getOptions());
        if (reason != null) {
            throw fieldError(field, value, reason);
        }
    }

    private Mono<Void> validateReferences(ShowType type, Map<String, String> data,
        Map<String, String> oldData) {
        if (type.getSpec().getFields() == null || data == null) {
            return Mono.empty();
        }
        return Flux.fromIterable(type.getSpec().getFields())
            .filter(field -> "reference".equals(field.getType()))
            // Unchanged references were validated on write; the target type may
            // have changed since then, so only re-check values the caller edited.
            .filter(field -> !Objects.equals(data.get(field.getKey()),
                oldData.get(field.getKey())))
            .concatMap(field -> referenceService.validate(field, data.get(field.getKey())))
            .then();
    }

    private ApiException fieldError(FieldDef field, String value, String reason) {
        return ApiException.validation(reason,
            Map.of("key", field.getKey(), "value", value, "reason", reason));
    }
}