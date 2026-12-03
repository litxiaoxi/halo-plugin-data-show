package cn.litx.showdata.service;

import cn.litx.showdata.extension.ShowEndpoint;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.extension.index.query.Queries;

/**
 * Resolves the logical endpoint name from the single physical route.
 */
@Component
@RequiredArgsConstructor
public class EndpointService {

    private final ReactiveExtensionClient client;

    public Mono<ShowEndpoint> resolve(String path) {
        return findAny(path)
            .filter(endpoint -> !Boolean.FALSE.equals(endpoint.getSpec().getEnabled()));
    }

    /**
     * Finds an endpoint regardless of enabled state. Used by management tools so
     * disabled endpoints can still be inspected, edited and deleted.
     */
    public Mono<ShowEndpoint> findAny(String path) {
        if (path == null || path.isBlank()) {
            return Mono.empty();
        }
        var options = ListOptions.builder()
            .fieldQuery(Queries.equal("spec.path", path))
            .build();
        // Path uniqueness is case-insensitive, so a lookup with different casing
        // must still resolve the single matching endpoint.
        return client.listAll(ShowEndpoint.class, options, Sort.unsorted()).next()
            .switchIfEmpty(client.listAll(ShowEndpoint.class, ListOptions.builder().build(),
                    Sort.unsorted())
                .filter(endpoint -> endpoint.getSpec().getPath() != null
                    && endpoint.getSpec().getPath().equalsIgnoreCase(path))
                .next());
    }

    public Flux<ShowEndpoint> listAll() {
        return client.listAll(ShowEndpoint.class, ListOptions.builder().build(),
            Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }
}