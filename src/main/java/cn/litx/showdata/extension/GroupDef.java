package cn.litx.showdata.extension;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Data;

/**
 * One group inside an aggregate {@link ShowEndpoint}.
 */
@Data
@Schema(name = "ShowEndpointGroup")
public class GroupDef {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 30,
        pattern = "^(?!(?:path|mode|query|type|total|items)$)[a-z][a-zA-Z0-9]*$",
        description = "Key of the group in the response; reserved words rejected")
    private String key;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private String typeSlug;

    private List<String> fields;

    /** Maximum items returned by this group; defaults to 100 and is capped by maxLimit. */
    private Integer limit;

    private String defaultSort;
}