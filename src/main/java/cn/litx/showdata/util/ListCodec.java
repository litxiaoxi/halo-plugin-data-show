package cn.litx.showdata.util;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Encodes/decodes multi-value fields stored as one string.
 *
 * <p>The storage format is deliberately simple: {@code 江滩|日落|武汉}. The same
 * separator is used for {@code list}, {@code list_image} and multiple references.</p>
 */
public final class ListCodec {

    public static final String DEFAULT_SEPARATOR = "|";

    private ListCodec() {
    }

    public static String separator(String configured) {
        return configured == null || configured.isEmpty() ? DEFAULT_SEPARATOR : configured;
    }

    public static List<String> decode(String raw, String configuredSeparator) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        var separator = separator(configuredSeparator);
        return Arrays.stream(raw.split(Pattern.quote(separator), -1))
            .map(String::trim)
            .filter(item -> !item.isEmpty())
            .toList();
    }

    public static String encode(Collection<String> values, String configuredSeparator) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        var separator = separator(configuredSeparator);
        return values.stream()
            .filter(value -> value != null && !value.isBlank())
            .map(String::trim)
            .reduce((left, right) -> left + separator + right)
            .orElse("");
    }

    /**
     * Decodes a list for public output, converting items to their native JSON
     * shape: number items become {@link BigDecimal} and boolean items become
     * {@link Boolean}; other item types stay strings. Values that fail to parse
     * are left as strings defensively (record writes already reject them).
     */
    public static List<Object> decodeTyped(String raw, String configuredSeparator,
        String itemType) {
        return decode(raw, configuredSeparator).stream()
            .map(item -> typedItem(item, itemType))
            .toList();
    }

    private static Object typedItem(String item, String itemType) {
        if ("number".equals(itemType)) {
            try {
                return new BigDecimal(item);
            } catch (NumberFormatException e) {
                return item;
            }
        }
        if ("boolean".equals(itemType)) {
            if ("true".equalsIgnoreCase(item)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(item)) {
                return Boolean.FALSE;
            }
        }
        return item;
    }
}