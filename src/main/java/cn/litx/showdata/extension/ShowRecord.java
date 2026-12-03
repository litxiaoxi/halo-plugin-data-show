package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * One data entry belonging to a {@link ShowType}.
 *
 * <p>All business values live in {@code spec.data}. Values are strings so adding
 * a dynamic field never changes the storage shape; the console converts
 * number/boolean/list values before submitting.</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = "show-data.halo.run", version = "v1alpha1", kind = "ShowRecord",
    plural = "showrecords", singular = "showrecord")
public class ShowRecord extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowRecordSpec")
    public static class Spec {

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private String typeSlug;

        @Schema(maxProperties = 200)
        private Map<String, String> data;

        /** Free-form namespace, never output unless explicitly whitelisted. */
        @Schema(maxProperties = 50)
        private Map<String, String> extras;

        /** Sort weight; smaller first. null is treated as 100. */
        private Integer weight;

        /** null means enabled. */
        private Boolean enabled;
    }
}