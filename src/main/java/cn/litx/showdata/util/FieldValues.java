package cn.litx.showdata.util;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * Shared scalar value checks used by both type writes (default values) and
 * record writes (field values and list items), so the two paths cannot drift.
 */
public final class FieldValues {

    private FieldValues() {
    }

    /**
     * Returns {@code null} when the value is valid (blank values are always legal),
     * otherwise a short reason suitable for an error message.
     */
    public static String check(String type, String value, List<String> options) {
        if (type == null || value == null || value.isBlank()) {
            return null;
        }
        return switch (type) {
            case "number" -> checkNumber(value);
            case "date" -> checkDate(value);
            case "boolean" -> checkBoolean(value);
            case "select" -> checkSelect(value, options);
            default -> null;
        };
    }

    private static String checkNumber(String value) {
        try {
            new BigDecimal(value.trim());
            return null;
        } catch (NumberFormatException e) {
            return "必须是数字";
        }
    }

    private static String checkDate(String value) {
        try {
            LocalDate.parse(value.trim());
            return null;
        } catch (DateTimeParseException e) {
            return "必须是合法日期（yyyy-MM-dd）";
        }
    }

    private static String checkBoolean(String value) {
        return "true".equalsIgnoreCase(value.trim()) || "false".equalsIgnoreCase(value.trim())
            ? null : "必须是 true 或 false";
    }

    private static String checkSelect(String value, List<String> options) {
        if (options == null || options.isEmpty()) {
            return null;
        }
        return options.contains(value) ? null : "必须是 options 中的值";
    }
}