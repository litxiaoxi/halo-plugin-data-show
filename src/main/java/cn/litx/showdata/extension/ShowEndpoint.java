package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * A public logical endpoint served by the single physical route
 * {@code GET /showData/{path}}.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = "show-data.halo.run", version = "v1alpha1", kind = "ShowEndpoint",
    plural = "showendpoints", singular = "showendpoint")
public class ShowEndpoint extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowEndpointSpec")
    public static class Spec {

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 40,
            pattern = "^[a-zA-Z][a-zA-Z0-9-]*$",
            description = "Path segment after /showData/; camelCase is allowed")
        private String path;

        @Schema(allowableValues = {"single", "aggregate"})
        private String mode;

        // ---- single ----
        private String typeSlug;
        private List<String> fields;

        // ---- aggregate ----
        // The runtime cap must also hold on the standard write path, where
        // EndpointWriteService is not involved.
        @ArraySchema(minItems = 0, maxItems = 6)
        private List<GroupDef> groups;

        // ---- shared ----
        /** null means true; only weight is exposed to callers. */
        private Boolean allowSort;
        private String defaultSort;
        /** Defaults to 100, hard-capped at 200. */
        private Integer maxLimit;
        /** null means enabled; false makes the endpoint 404. */
        private Boolean enabled;
        private String description;
    }
}