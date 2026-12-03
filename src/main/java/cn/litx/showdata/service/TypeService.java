package cn.litx.showdata.service;

import cn.litx.showdata.extension.ShowType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.extension.index.query.Queries;

/**
 * Reads ShowType definitions by slug.
 */
@Component
@RequiredArgsConstructor
public class TypeService {

    private final ReactiveExtensionClient client;

    /**
     * Finds a type for public consumption. A disabled type is treated as missing.
     */
    public Mono<ShowType> find(String slug) {
        return findAny(slug)
            .filter(type -> !Boolean.FALSE.equals(type.getSpec().getEnabled()));
    }

    /**
     * Finds a type including disabled ones. Used by console validation and
     * reference integrity checks.
     */
    public Mono<ShowType> findAny(String slug) {
        if (slug == null || slug.isBlank()) {
            return Mono.empty();
        }
        var options = ListOptions.builder()
            .fieldQuery(Queries.equal("spec.slug", slug))
            .build();
        return client.listAll(ShowType.class, options, Sort.unsorted()).next();
    }

    public Flux<ShowType> listAll() {
        return client.listAll(ShowType.class, ListOptions.builder().build(),
            Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }
}