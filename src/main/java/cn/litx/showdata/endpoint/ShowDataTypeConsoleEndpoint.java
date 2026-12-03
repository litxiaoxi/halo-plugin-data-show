package cn.litx.showdata.endpoint;

import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.TypeWriteService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.webflux.core.fn.SpringdocRouteBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.endpoint.CustomEndpoint;
import run.halo.app.extension.GroupVersion;

/**
 * Validating write path for ShowType.
 *
 * <p>JSON Schema can enforce the shape of each FieldDef but not uniqueness of
 * keys inside the array, so type writes go through this endpoint. The actual
 * validation lives in {@link TypeWriteService} so MCP tools share it.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShowDataTypeConsoleEndpoint implements CustomEndpoint {

    private final TypeWriteService typeWriteService;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return SpringdocRouteBuilder.route()
            .POST("/types", this::create, builder -> builder.operationId("createShowType")
                .tag("ShowDataConsole").description("新建类型（校验字段 key）"))
            .PUT("/types/{name}", this::update, builder -> builder.operationId("updateShowType")
                .tag("ShowDataConsole").description("更新类型（校验字段 key / slug 变更）"))
            .DELETE("/types/{name}", this::delete,
                builder -> builder.operationId("deleteShowType")
                    .tag("ShowDataConsole").description("删除类型（引用保护）"))
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("console.api.show-data.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> create(ServerRequest request) {
        return request.bodyToMono(ShowType.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(typeWriteService::create)
            .flatMap(saved -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(saved))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> update(ServerRequest request) {
        var name = request.pathVariable("name");
        return request.bodyToMono(ShowType.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(type -> typeWriteService.update(name, type))
            .flatMap(updated -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(updated))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> delete(ServerRequest request) {
        var name = request.pathVariable("name");
        return typeWriteService.delete(name)
            .then(ServerResponse.noContent().build())
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> handleError(Throwable throwable) {
        if (throwable instanceof ApiException error) {
            return ServerResponse.status(error.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(error.getBody());
        }
        for (var current = throwable; current != null; current = current.getCause()) {
            var name = current.getClass().getName();
            if ("org.springframework.web.server.ServerWebInputException".equals(name)
                || "org.springframework.core.codec.DecodingException".equals(name)) {
                return ServerResponse.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("error", "invalid_body",
                        "message", "请求体不是合法 JSON 或字段类型不正确"));
            }
        }
        log.error("Show data console type write failed", throwable);
        return ServerResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("error", "internal_error", "message", "保存失败"));
    }
}