package cn.litx.showdata.service;

import cn.litx.showdata.dto.Paged;
import cn.litx.showdata.extension.ShowRecord;
import java.util.ArrayList;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.extension.index.query.Queries;

/**
 * Record queries used by the public API.
 *
 * <p>Halo's {@code PageRequest} is page-based; the public contract exposes
 * {@code offset}, so this service uses {@code countBy} + {@code listAll(skip/take)}.
 * Data volume is intentionally small (the design's threshold is 500 records).</p>
 */
@Component
@RequiredArgsConstructor
public class RecordService {

    private final ReactiveExtensionClient client;

    public Mono<Paged<ShowRecord>> listPublicPage(String typeSlug, int limit, int offset,
        Sort sort) {
        var options = ListOptions.builder()
            .fieldQuery(Queries.and(
                Queries.equal("spec.typeSlug", typeSlug),
                Queries.equal("spec.enabled", true)))
            .build();
        return Mono.zip(
            client.countBy(ShowRecord.class, options),
            client.listAll(ShowRecord.class, options, sort)
                .skip(offset)
                .take(limit)
                .collectList(),
            (total, items) -> new Paged<>(items, total, limit, offset));
    }

    /**
     * Lists all records of a type regardless of enabled state. Used for reference
     * integrity checks and console-side counting.
     */
    public Flux<ShowRecord> listByType(String typeSlug) {
        var options = ListOptions.builder()
            .fieldQuery(Queries.equal("spec.typeSlug", typeSlug))
            .build();
        return client.listAll(ShowRecord.class, options,
            Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }

    public Flux<ShowRecord> listAll() {
        return client.listAll(ShowRecord.class, ListOptions.builder().build(),
            Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }

    public Mono<ShowRecord> fetch(String name) {
        return client.fetch(ShowRecord.class, name);
    }

    /**
     * Fetches many records in one extension-store query. Used by {@code expand}
     * so a page of references does not turn into one sequential read per name.
     */
    public Flux<ShowRecord> fetchAll(Collection<String> names) {
        if (names == null || names.isEmpty()) {
            return Flux.empty();
        }
        var options = ListOptions.builder()
            .fieldQuery(Queries.in("metadata.name", new ArrayList<Object>(names)))
            .build();
        return client.listAll(ShowRecord.class, options, Sort.unsorted());
    }

    public Mono<Long> countByType(String typeSlug) {
        var options = ListOptions.builder()
            .fieldQuery(Queries.equal("spec.typeSlug", typeSlug))
            .build();
        return client.countBy(ShowRecord.class, options);
    }
}