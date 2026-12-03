package cn.litx.showdata.util;

import java.util.Locale;
import java.util.UUID;

/**
 * Metadata name helpers.
 *
 * <p>Halo metadata names must be RFC1123-style lowercase, so the endpoint path
 * keeps its camelCase for URLs while the metadata name is lowercased.</p>
 */
public final class Names {

    private Names() {
    }

    public static String typeName(String slug) {
        return "type-" + slug;
    }

    public static String endpointName(String path) {
        return "ep-" + path.toLowerCase(Locale.ROOT);
    }

    public static String recordName() {
        return "rec-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    /** Group identity is its display name; the metadata name only needs to be unique. */
    public static String groupName() {
        return "group-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}