package cn.litx.showdata.util;

import java.util.List;

/**
 * Single source of truth for supported dynamic field types.
 *
 * <p>{@code FieldDef} keeps the same values in its OpenAPI {@code allowableValues}
 * annotation, which must stay a compile-time literal. Every Java-side check and
 * the MCP tool schema read this list so they cannot drift apart.</p>
 */
public final class FieldTypes {

    public static final List<String> ALL = List.of(
        "text", "textarea", "number", "date", "url", "image", "video",
        "select", "boolean", "color", "list", "list_image", "reference");

    /** Supported item types for {@code list} fields. */
    public static final List<String> LIST_ITEM_TYPES = List.of(
        "text", "number", "date", "url", "image", "video", "color", "boolean", "select");

    private FieldTypes() {
    }

    public static boolean supports(String type) {
        return type != null && ALL.contains(type);
    }

    public static boolean supportsItemType(String itemType) {
        return itemType != null && LIST_ITEM_TYPES.contains(itemType);
    }

    /** {@code list_image} is the legacy alias of {@code list} with image items. */
    public static boolean isListType(String type) {
        return "list".equals(type) || "list_image".equals(type);
    }

    /**
     * Effective item type for a list field. Returns {@code null} for non-list types.
     * Legacy {@code list_image} is always image; a plain {@code list} defaults to text.
     */
    public static String itemTypeOf(String type, String itemType) {
        if ("list_image".equals(type)) {
            return "image";
        }
        if ("list".equals(type)) {
            return supportsItemType(itemType) ? itemType : "text";
        }
        return null;
    }
}