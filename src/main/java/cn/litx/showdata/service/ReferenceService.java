package cn.litx.showdata.service;

import cn.litx.showdata.extension.FieldDef;
import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.util.ListCodec;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Foreign-key validation and reference counting.
 *
 * <p>References store the target record's {@code metadata.name}, not its display
 * name, so renaming a category never breaks the link.</p>
 */
@Component
@RequiredArgsConstructor
public class ReferenceService {

    private final TypeService typeService;
    private final RecordService recordService;
    private final EndpointService endpointService;

    /**
     * Validates one reference field value: target type exists and every referenced
     * record exists and belongs to that type.
     */
    public Mono<Void> validate(FieldDef field, String raw) {
        if (raw == null || raw.isBlank()) {
            return Mono.empty();
        }
        var targetSlug = field.getRefTypeSlug();
        if (targetSlug == null || targetSlug.isBlank()) {
            return Mono.error(ApiException.validation("引用字段缺少目标类型",
                Map.of("field", field.getKey())));
        }
        var names = Boolean.TRUE.equals(field.getMultiple())
            ? ListCodec.decode(raw, field.getListSeparator())
            : List.of(raw.trim());
        return typeService.findAny(targetSlug)
            .switchIfEmpty(Mono.error(ApiException.validation("引用的类型不存在",
                Map.of("field", field.getKey(), "refTypeSlug", targetSlug))))
            .flatMapMany(type -> Flux.fromIterable(names))
            .concatMap(name -> recordService.fetch(name)
                .filter(record -> targetSlug.equals(record.getSpec().getTypeSlug()))
                .switchIfEmpty(Mono.error(ApiException.validation("引用的记录不存在",
                    Map.of("field", field.getKey(), "value", name,
                        "refTypeSlug", targetSlug)))))
            .then();
    }

    /**
     * Counts other records that reference {@code targetName} of
     * {@code targetTypeSlug}. The target record itself is excluded.
     */
    public Mono<Long> countReferences(String targetTypeSlug, String targetName) {
        return typeService.listAll()
            .filter(type -> hasReferenceTo(type, targetTypeSlug))
            .flatMap(type -> recordService.listByType(type.getSpec().getSlug())
                .filter(record -> !targetName.equals(record.getMetadata().getName()))
                .filter(record -> referencesName(record, type, targetTypeSlug, targetName))
                .count())
            .reduce(0L, Long::sum);
    }

    /**
     * Counts endpoints that reference a type, either as a single type or as an
     * aggregate group.
     */
    public Mono<Long> countEndpointReferences(String typeSlug) {
        return endpointService.listAll()
            .filter(endpoint -> typeSlug.equals(endpoint.getSpec().getTypeSlug())
                || (endpoint.getSpec().getGroups() != null
                    && endpoint.getSpec().getGroups().stream()
                    .anyMatch(group -> typeSlug.equals(group.getTypeSlug()))))
            .count();
    }

    /**
     * Counts reference field definitions in <em>other</em> types that point at a
     * type. A type's own fields do not block deletion; slug renames of a
     * self-referencing type are handled separately by the write service.
     */
    public Mono<Long> countFieldReferences(String typeSlug) {
        return typeService.listAll()
            .filter(type -> !typeSlug.equals(type.getSpec().getSlug()))
            .map(type -> {
                if (type.getSpec().getFields() == null) {
                    return 0L;
                }
                return type.getSpec().getFields().stream()
                    .filter(field -> "reference".equals(field.getType())
                        && typeSlug.equals(field.getRefTypeSlug()))
                    .count();
            })
            .reduce(0L, Long::sum);
    }

    public boolean referencesName(ShowRecord record, ShowType sourceType,
        String targetTypeSlug, String targetName) {
        if (record.getSpec().getData() == null || sourceType.getSpec().getFields() == null) {
            return false;
        }
        for (var field : sourceType.getSpec().getFields()) {
            if (!"reference".equals(field.getType())
                || !targetTypeSlug.equals(field.getRefTypeSlug())) {
                continue;
            }
            var raw = record.getSpec().getData().get(field.getKey());
            if (raw == null || raw.isBlank()) {
                continue;
            }
            var values = Boolean.TRUE.equals(field.getMultiple())
                ? ListCodec.decode(raw, field.getListSeparator())
                : List.of(raw.trim());
            if (values.contains(targetName)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasReferenceTo(ShowType type, String targetTypeSlug) {
        return type.getSpec().getFields() != null
            && type.getSpec().getFields().stream()
            .anyMatch(field -> "reference".equals(field.getType())
                && targetTypeSlug.equals(field.getRefTypeSlug()));
    }
}