package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Data;

/**
 * One dynamic field definition inside a {@link ShowType}.
 *
 * <p>This is intentionally a plain POJO: the list length and the fields inside it
 * are decided by data, not by Java. Halo validates the generated OpenAPI schema,
 * so annotations such as {@code pattern} and {@code allowableValues} are enforced
 * on every write.</p>
 */
@Data
@Schema(name = "ShowFieldDef")
public class FieldDef {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 40,
        // Reserved words would collide with the response envelope or fields.extras.
        pattern = "^(?!(?:name|total|weight|fields|extras|groups|mode|path|type)$)[a-z][a-zA-Z0-9_]*$",
        description = "Field key used in ShowRecord.spec.data and in API output; reserved words rejected")
    private String key;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 60)
    private String label;

    // Annotation values must be literals; keep in sync with FieldTypes.ALL.
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
        allowableValues = {"text", "textarea", "number", "date", "url", "image", "video",
            "select", "boolean", "color", "list", "list_image", "reference"},
        description = "Control type")
    private String type;

    /**
     * Item type for {@code list}; ignored by other types. Legacy {@code list_image}
     * always means image. Defaults to text when absent.
     */
    // Annotation values must be literals; keep in sync with FieldTypes.LIST_ITEM_TYPES.
    @Schema(allowableValues = {"text", "number", "date", "url", "image", "video",
        "color", "boolean", "select"},
        description = "Item type for list fields; legacy list_image implies image, defaults to text")
    private String itemType;

    private String defaultValue;

    /** Options for {@code select}; stored as strings. */
    private List<String> options;

    /** Separator used by {@code list} / {@code list_image} / multiple references. */
    private String listSeparator;

    /** Maximum items for {@code list}; defaults to 20. */
    private Integer maxItems;

    private String placeholder;

    private String help;

    /** Display order in the console form. */
    private Integer order;

    // ---- reference ----

    /** Target ShowType slug when {@code type=reference}. */
    private String refTypeSlug;

    /** Whether the reference points at multiple records. */
    private Boolean multiple;

    /** Field used to label a referenced record in selectors; defaults to title. */
    private String refDisplayField;
}