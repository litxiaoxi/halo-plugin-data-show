package cn.litx.showdata.service;

import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.util.Names;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Validating write path for {@link ShowEndpoint}.
 *
 * <p>The console currently writes endpoints through the standard API, but MCP
 * needs the same business rules: path uniqueness (case-insensitive), type and
 * field-whitelist existence, aggregate group shape and 1-200 limits.</p>
 */
@Component
@RequiredArgsConstructor
public class EndpointWriteService {

    /** Hard cap from DESIGN §10: one anonymous request must not fan out into
     * unbounded per-group queries. */
    public static final int MAX_GROUPS = 6;

    private static final Set<String> RESERVED_GROUP_KEYS = Set.of(
        "path", "mode", "query", "type", "total", "items");

    private static final Set<String> SUPPORTED_SORTS = Set.of("weight.asc", "weight.desc");

    private final ReactiveExtensionClient client;
    private final EndpointService endpointService;
    private final TypeService typeService;

    public Mono<ShowEndpoint> create(ShowEndpoint endpoint) {
        if (endpoint == null || endpoint.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (endpoint.getMetadata() == null) {
            endpoint.setMetadata(new Metadata());
        }
        normalize(endpoint);
        return ensureMetadataName(endpoint)
            .flatMap(value -> validate(value, null))
            .flatMap(client::create);
    }

    public Mono<ShowEndpoint> update(String name, ShowEndpoint endpoint) {
        if (endpoint == null || endpoint.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (endpoint.getMetadata() == null) {
            endpoint.setMetadata(new Metadata());
        }
        endpoint.getMetadata().setName(name);
        normalize(endpoint);
        return client.fetch(ShowEndpoint.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "endpoint_not_found", "接口不存在", Map.of("name", name))))
            .flatMap(old -> validate(endpoint, old))
            .flatMap(client::update);
    }

    public Mono<Void> delete(String name) {
        return client.fetch(ShowEndpoint.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "endpoint_not_found", "接口不存在", Map.of("name", name))))
            .flatMap(client::delete)
            .then();
    }

    private Mono<ShowEndpoint> ensureMetadataName(ShowEndpoint endpoint) {
        var name = endpoint.getMetadata().getName();
        if (name != null && !name.isBlank()) {
            return Mono.just(endpoint);
        }
        var base = Names.endpointName(endpoint.getSpec().getPath());
        return endpointService.listAll()
            .map(existing -> existing.getMetadata().getName())
            .collectList()
            .doOnNext(used -> {
                var candidate = base;
                var suffix = 2;
                while (used.contains(candidate)) {
                    candidate = base + "-" + suffix;
                    suffix += 1;
                }
                endpoint.getMetadata().setName(candidate);
            })
            .thenReturn(endpoint);
    }

    private void normalize(ShowEndpoint endpoint) {
        var spec = endpoint.getSpec();
        if (spec.getPath() != null) {
            spec.setPath(spec.getPath().trim());
        }
        var mode = spec.getMode() == null || spec.getMode().isBlank()
            ? "single" : spec.getMode().trim().toLowerCase(Locale.ROOT);
        spec.setMode(mode);
        if (spec.getDescription() != null) {
            spec.setDescription(spec.getDescription().trim());
        }
        if (spec.getDefaultSort() != null) {
            spec.setDefaultSort(spec.getDefaultSort().trim());
        }

        if ("aggregate".equals(mode)) {
            spec.setTypeSlug(null);
            spec.setFields(null);
            if (spec.getGroups() != null) {
                for (var group : spec.getGroups()) {
                    if (group.getKey() != null) {
                        group.setKey(group.getKey().trim());
                    }
                    if (group.getTypeSlug() != null) {
                        group.setTypeSlug(group.getTypeSlug().trim());
                    }
                    if (group.getDefaultSort() != null) {
                        group.setDefaultSort(group.getDefaultSort().trim());
                    }
                    group.setFields(normalizeList(group.getFields()));
                }
            }
        } else {
            spec.setGroups(null);
            spec.setFields(normalizeList(spec.getFields()));
        }
    }

    private static List<String> normalizeList(List<String> values) {
        if (values == null) {
            return null;
        }
        var result = new LinkedHashSet<String>();
        for (var value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value.trim());
            }
        }
        return List.copyOf(result);
    }

    private Mono<ShowEndpoint> validate(ShowEndpoint endpoint, ShowEndpoint old) {
        try {
            validateSync(endpoint);
        } catch (ApiException error) {
            return Mono.error(error);
        }
        return validatePath(endpoint, old)
            .then(validateFieldWhitelists(endpoint))
            .thenReturn(endpoint);
    }

    private void validateSync(ShowEndpoint endpoint) {
        var spec = endpoint.getSpec();
        var path = spec.getPath();
        if (path == null || !path.matches("^[a-zA-Z][a-zA-Z0-9-]*$")) {
            throw ApiException.validation("路径需以字母开头，只含字母、数字和短横线",
                Map.of("path", path == null ? "" : path));
        }
        if (path.length() > 40) {
            throw ApiException.validation("路径最多 40 个字符", Map.of("path", path));
        }
        var mode = spec.getMode();
        if (!"single".equals(mode) && !"aggregate".equals(mode)) {
            throw ApiException.validation("mode 只能是 single 或 aggregate",
                Map.of("mode", mode == null ? "" : mode));
        }
        if (spec.getDescription() != null && spec.getDescription().length() > 200) {
            throw ApiException.validation("说明最多 200 个字符", null);
        }
        if (spec.getMaxLimit() != null
            && (spec.getMaxLimit() < 1 || spec.getMaxLimit() > 200)) {
            throw ApiException.validation("maxLimit 必须在 1-200 之间",
                Map.of("maxLimit", spec.getMaxLimit()));
        }
        if (spec.getDefaultSort() != null && !spec.getDefaultSort().isBlank()
            && !SUPPORTED_SORTS.contains(spec.getDefaultSort())) {
            throw ApiException.validation("defaultSort 只支持 weight.asc / weight.desc",
                Map.of("defaultSort", spec.getDefaultSort()));
        }

        if ("single".equals(mode)) {
            if (spec.getTypeSlug() == null || spec.getTypeSlug().isBlank()) {
                throw ApiException.validation("single 接口必须指定 typeSlug", null);
            }
            return;
        }

        var groups = spec.getGroups();
        if (groups == null || groups.isEmpty()) {
            throw ApiException.validation("aggregate 接口至少需要一个分组", null);
        }
        if (groups.size() > MAX_GROUPS) {
            throw ApiException.validation("aggregate 接口最多 " + MAX_GROUPS + " 个分组",
                Map.of("groups", groups.size(), "max", MAX_GROUPS));
        }
        var keys = new HashSet<String>();
        for (var group : groups) {
            var key = group.getKey();
            if (key == null || !key.matches("^[a-z][a-zA-Z0-9]*$")) {
                throw ApiException.validation("分组 key 不合法",
                    Map.of("key", key == null ? "" : key));
            }
            if (key.length() > 30) {
                throw ApiException.validation("分组 key 最多 30 个字符", Map.of("key", key));
            }
            if (RESERVED_GROUP_KEYS.contains(key)) {
                throw ApiException.validation("分组 key 使用了保留字", Map.of("key", key));
            }
            if (!keys.add(key)) {
                throw ApiException.validation("分组 key 重复", Map.of("key", key));
            }
            if (group.getTypeSlug() == null || group.getTypeSlug().isBlank()) {
                throw ApiException.validation("分组缺少类型", Map.of("key", key));
            }
            if (group.getLimit() != null && (group.getLimit() < 1 || group.getLimit() > 200)) {
                throw ApiException.validation("分组 limit 必须在 1-200 之间",
                    Map.of("key", key, "limit", group.getLimit()));
            }
            if (group.getDefaultSort() != null && !group.getDefaultSort().isBlank()
                && !SUPPORTED_SORTS.contains(group.getDefaultSort())) {
                throw ApiException.validation("分组 defaultSort 只支持 weight.asc / weight.desc",
                    Map.of("key", key, "defaultSort", group.getDefaultSort()));
            }
        }
    }

    private Mono<Void> validatePath(ShowEndpoint endpoint, ShowEndpoint old) {
        var path = endpoint.getSpec().getPath();
        return endpointService.listAll()
            .filter(existing -> old == null
                || !existing.getMetadata().getName().equals(old.getMetadata().getName()))
            .filter(existing -> existing.getSpec().getPath() != null
                && existing.getSpec().getPath().equalsIgnoreCase(path))
            .next()
            .flatMap(existing -> Mono.error(ApiException.duplicate("spec.path", path)))
            .then();
    }

    private Mono<Void> validateFieldWhitelists(ShowEndpoint endpoint) {
        var spec = endpoint.getSpec();
        if ("single".equals(spec.getMode())) {
            return validateFields(spec.getTypeSlug(), spec.getFields());
        }
        return Flux.fromIterable(spec.getGroups())
            .concatMap(group -> validateFields(group.getTypeSlug(), group.getFields()))
            .then();
    }

    private Mono<Void> validateFields(String typeSlug, List<String> fields) {
        return typeService.findAny(typeSlug)
            .switchIfEmpty(Mono.error(ApiException.validation("类型不存在",
                Map.of("typeSlug", typeSlug == null ? "" : typeSlug))))
            .flatMap(type -> {
                if (fields == null || fields.isEmpty()) {
                    return Mono.empty();
                }
                var allowed = allowedFieldKeys(type);
                for (var field : fields) {
                    if (field.startsWith("extras.")) {
                        continue;
                    }
                    if (!allowed.contains(field)) {
                        return Mono.error(ApiException.validation("返回字段不属于该类型",
                            Map.of("field", field, "typeSlug", typeSlug)));
                    }
                }
                return Mono.empty();
            });
    }

    private static Set<String> allowedFieldKeys(ShowType type) {
        var result = new HashSet<String>();
        if (type.getSpec().getFields() != null) {
            for (var field : type.getSpec().getFields()) {
                result.add(field.getKey());
            }
        }
        return result;
    }
}