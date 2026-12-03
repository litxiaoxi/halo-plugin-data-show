package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * A logical data type (video, nav-link, nav-group ...).
 *
 * <p>The type itself is data: creating a type or adding a field never requires
 * changing Java code.</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = "show-data.halo.run", version = "v1alpha1", kind = "ShowType",
    plural = "showtypes", singular = "showtype")
public class ShowType extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowTypeSpec")
    public static class Spec {

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 32,
            pattern = "^[a-z][a-z0-9-]*$",
            description = "Stable type identifier; referenced by records and endpoints")
        private String slug;

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 60)
        private String displayName;

        @Schema(maxLength = 200)
        private String description;

        /**
         * Console-only grouping label, for example {@code 导航}. Blank or null
         * means ungrouped. The group is organizational metadata and never
         * affects public output or record validation.
         */
        @Schema(maxLength = 40)
        private String group;

        /** null means enabled; explicit false disables public data for this type. */
        private Boolean enabled;

        /**
         * Maximum number of records this type may hold; null means unlimited.
         * A value of 1 turns the type into a single site-configuration entry.
         * Existing records are never deleted when this limit is lowered.
         */
        private Integer maxRecords;

        @ArraySchema(minItems = 0, maxItems = 200)
        private List<FieldDef> fields;
    }
}