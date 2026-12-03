package cn.litx.showdata.util;

import org.springframework.data.domain.Sort;

/**
 * Maps the public sort contract to Halo's index names.
 *
 * <p>Halo compares the requested {@code Sort.Order.property} against the index
 * name, so the public {@code weight} must become {@code spec.weight}.</p>
 */
public final class Sorts {

    public static final String DEFAULT_SORT = "weight.asc";

    private Sorts() {
    }

    public static Sort publicSort(boolean allowSort, String requested, String defaultSort) {
        var effective = allowSort && requested != null && !requested.isBlank()
            ? requested : defaultSort;
        if (effective == null || effective.isBlank()) {
            effective = DEFAULT_SORT;
        }
        var primary = "weight.desc".equals(effective)
            ? Sort.by(Sort.Order.desc("spec.weight"))
            : Sort.by(Sort.Order.asc("spec.weight"));
        // Stable tie-break for equal weights.
        return primary.and(Sort.by(Sort.Order.asc("metadata.creationTimestamp")));
    }
}