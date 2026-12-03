package cn.litx.showdata.service;

import cn.litx.showdata.extension.ShowGroup;
import cn.litx.showdata.util.Names;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Validating write path for {@link ShowGroup}.
 *
 * <p>A group is referenced by its display name from {@code ShowType.spec.group}.
 * Renaming therefore rewrites assigned types; deleting is blocked while any type
 * still uses the group.</p>
 */
@Component
@RequiredArgsConstructor
public class GroupWriteService {

    private final ReactiveExtensionClient client;
    private final GroupService groupService;
    private final TypeService typeService;

    public Mono<ShowGroup> create(ShowGroup group) {
        if (group == null || group.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (group.getMetadata() == null) {
            group.setMetadata(new Metadata());
        }
        if (group.getMetadata().getName() == null
            || group.getMetadata().getName().isBlank()) {
            group.getMetadata().setName(Names.groupName());
        }
        try {
            // Trim and bound the display name before the uniqueness check so a
            // trailing-space duplicate cannot slip past into the unique index.
            validateSync(group);
        } catch (ApiException error) {
            return Mono.error(error);
        }
        return checkDisplayName(group, null)
            .then(Mono.just(group))
            .flatMap(client::create);
    }

    public Mono<ShowGroup> update(String name, ShowGroup group) {
        if (group == null || group.getSpec() == null) {
            return Mono.error(ApiException.validation("spec 不能为空", null));
        }
        if (group.getMetadata() == null) {
            group.setMetadata(new Metadata());
        }
        group.getMetadata().setName(name);
        return groupService.findAny(name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "group_not_found", "分组不存在", Map.of("name", name))))
            .flatMap(old -> {
                try {
                    validateSync(group);
                } catch (ApiException error) {
                    return Mono.error(error);
                }
                return checkDisplayName(group, old)
                    .then(renameTypesIfNeeded(old, group))
                    .then(client.update(group));
            });
    }

    public Mono<Void> delete(String name) {
        return client.fetch(ShowGroup.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "group_not_found", "分组不存在", Map.of("name", name))))
            .flatMap(group -> countAssignedTypes(group.getSpec().getDisplayName())
                .flatMap(count -> {
                    if (count > 0) {
                        return Mono.error(ApiException.resourceInUse(
                            "分组仍被类型使用，无法删除",
                            Map.of("types", count,
                                "group", group.getSpec().getDisplayName())));
                    }
                    return client.delete(group).then();
                }));
    }

    private void validateSync(ShowGroup group) {
        var spec = group.getSpec();
        var displayName = spec.getDisplayName();
        if (displayName == null || displayName.isBlank()) {
            throw ApiException.validation("分组名不能为空", null);
        }
        displayName = displayName.trim();
        spec.setDisplayName(displayName);
        if (displayName.length() > 40) {
            throw ApiException.validation("分组名最多 40 个字符",
                Map.of("displayName", displayName));
        }
        if (spec.getDescription() != null) {
            spec.setDescription(spec.getDescription().trim());
            if (spec.getDescription().length() > 200) {
                throw ApiException.validation("分组说明最多 200 个字符", null);
            }
        }
        var order = spec.getOrder();
        if (order != null && (order < 0 || order > 9999)) {
            throw ApiException.validation("排序需在 0–9999 之间",
                Map.of("order", order));
        }
    }

    private Mono<Void> checkDisplayName(ShowGroup group, ShowGroup old) {
        var displayName = group.getSpec().getDisplayName();
        return groupService.listAll()
            .filter(existing -> old == null
                || !existing.getMetadata().getName().equals(old.getMetadata().getName()))
            .filter(existing -> Objects.equals(
                existing.getSpec().getDisplayName(), displayName))
            .next()
            .flatMap(existing -> Mono.error(ApiException.duplicate(
                "spec.displayName", displayName)))
            .then();
    }

    private Mono<Void> renameTypesIfNeeded(ShowGroup old, ShowGroup updated) {
        var oldName = old.getSpec().getDisplayName();
        var newName = updated.getSpec().getDisplayName();
        if (Objects.equals(oldName, newName) || oldName == null) {
            return Mono.empty();
        }
        return typeService.listAll()
            .filter(type -> type.getSpec() != null
                && oldName.equals(type.getSpec().getGroup()))
            .concatMap(type -> {
                type.getSpec().setGroup(newName);
                return client.update(type);
            })
            .then();
    }

    private Mono<Long> countAssignedTypes(String groupName) {
        if (groupName == null) {
            return Mono.just(0L);
        }
        return typeService.listAll()
            .filter(type -> type.getSpec() != null
                && groupName.equals(type.getSpec().getGroup()))
            .count();
    }
}