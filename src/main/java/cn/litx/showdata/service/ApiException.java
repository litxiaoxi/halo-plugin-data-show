package cn.litx.showdata.service;

import java.util.LinkedHashMap;
import java.util.Map;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * A failure that already knows the HTTP status and response body.
 *
 * <p>Read endpoints are permissive about bad parameters, but write endpoints and
 * configuration errors must be explicit, so both custom endpoints translate this
 * exception directly.</p>
 */
@Getter
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final Map<String, Object> body;

    public ApiException(HttpStatus status, String error, String message,
        Map<String, Object> details) {
        super(message);
        this.status = status;
        var payload = new LinkedHashMap<String, Object>();
        payload.put("error", error);
        if (message != null) {
            payload.put("message", message);
        }
        if (details != null) {
            details.forEach((key, value) -> {
                if (value != null) {
                    payload.put(key, value);
                }
            });
        }
        this.body = payload;
    }

    public static ApiException validation(String message, Map<String, Object> fields) {
        return new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", message, fields);
    }

    public static ApiException typeNotFound(String typeSlug) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "type_not_found",
            "类型不存在或已停用", Map.of("typeSlug", typeSlug == null ? "" : typeSlug));
    }

    public static ApiException endpointNotFound(String path) {
        return new ApiException(HttpStatus.NOT_FOUND, "endpoint_not_found",
            "接口不存在或已停用", Map.of("path", path == null ? "" : path));
    }

    public static ApiException resourceInUse(String message, Map<String, Object> details) {
        return new ApiException(HttpStatus.CONFLICT, "resource_in_use", message, details);
    }

    public static ApiException recordLimitReached(long current, int maxRecords) {
        return new ApiException(HttpStatus.CONFLICT, "record_limit_reached",
            maxRecords == 1 ? "该类型仅允许 1 条数据"
                : "该类型最多允许 " + maxRecords + " 条数据",
            Map.of("current", current, "maxRecords", maxRecords));
    }

    public static ApiException duplicate(String field, String value) {
        return new ApiException(HttpStatus.CONFLICT, "duplicate", "唯一标识已存在",
            Map.of("field", field, "value", value == null ? "" : value));
    }
}