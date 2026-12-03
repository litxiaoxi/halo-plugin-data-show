package cn.litx.showdata.endpoint;

import cn.litx.showdata.extension.ShowGroup;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.GroupWriteService;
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
 * Validating write path for {@link ShowGroup}.
 *
 * <p>Rename updates every type assigned to the group; delete is blocked while
 * types still reference it. The standard API stays read-only for editors.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShowDataGroupConsoleEndpoint implements CustomEndpoint {

    private final GroupWriteService groupWriteService;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return SpringdocRouteBuilder.route()
            .POST("/groups", this::create,
                builder -> builder.operationId("createShowGroup")
                    .tag("ShowDataConsole").description("新建类型分组"))
            .PUT("/groups/{name}", this::update,
                builder -> builder.operationId("updateShowGroup")
                    .tag("ShowDataConsole").description("更新分组（重命名同步类型）"))
            .DELETE("/groups/{name}", this::delete,
                builder -> builder.operationId("deleteShowGroup")
                    .tag("ShowDataConsole").description("删除分组（引用保护）"))
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("console.api.show-data.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> create(ServerRequest request) {
        return request.bodyToMono(ShowGroup.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(groupWriteService::create)
            .flatMap(saved -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(saved))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> update(ServerRequest request) {
        var name = request.pathVariable("name");
        return request.bodyToMono(ShowGroup.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(group -> groupWriteService.update(name, group))
            .flatMap(updated -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(updated))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> delete(ServerRequest request) {
        var name = request.pathVariable("name");
        return groupWriteService.delete(name)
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
        log.error("Show data console group write failed", throwable);
        return ServerResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("error", "internal_error", "message", "保存失败"));
    }
}