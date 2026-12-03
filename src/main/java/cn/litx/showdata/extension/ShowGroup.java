package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * Console grouping for data types, for example "导航".
 *
 * <p>{@link ShowType.Spec#getGroup()} stores the group's display name so existing
 * values keep working. Renaming a group updates every assigned type; deleting a
 * group is blocked while types still reference it.</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = "show-data.halo.run", version = "v1alpha1", kind = "ShowGroup",
    plural = "showgroups", singular = "showgroup")
public class ShowGroup extends AbstractExtension {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private Spec spec;

    @Data
    @Schema(name = "ShowGroupSpec")
    public static class Spec {

        /** Also the value stored in {@link ShowType.Spec#getGroup()}. */
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 40)
        private String displayName;

        @Schema(maxLength = 200)
        private String description;

        /** Sort key; null sorts as 100. Lower values appear first. */
        private Integer order;
    }
}