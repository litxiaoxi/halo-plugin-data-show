package cn.litx.showdata.service;

import cn.litx.showdata.extension.ShowGroup;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Reads {@link ShowGroup} definitions. Sorting by {@code spec.order} happens in
 * the console because there is deliberately no index on a management-only field.
 */
@Component
@RequiredArgsConstructor
public class GroupService {

    private final ReactiveExtensionClient client;

    public Mono<ShowGroup> findAny(String name) {
        return client.fetch(ShowGroup.class, name);
    }

    public Flux<ShowGroup> listAll() {
        return client.listAll(ShowGroup.class, ListOptions.builder().build(),
            Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }
}