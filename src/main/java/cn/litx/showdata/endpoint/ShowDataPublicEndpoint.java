package cn.litx.showdata.endpoint;

import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.EndpointService;
import cn.litx.showdata.service.ResponseAssembler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.webflux.core.fn.SpringdocRouteBuilder;
import org.springframework.http.HttpHeaders;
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
 * Single physical route for every logical endpoint:
 * {@code GET /apis/api.show-data.halo.run/v1alpha1/showData/{path}}.
 *
 * <p>An RBAC rule for resource {@code showData} covers all dynamic endpoints, so
 * adding an endpoint never requires editing the role template.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShowDataPublicEndpoint implements CustomEndpoint {

    private static final String TAG = "ShowDataPublic";

    private final EndpointService endpointService;
    private final ResponseAssembler assembler;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return SpringdocRouteBuilder.route()
            .GET("/showData/{path}", this::serve,
                builder -> builder.operationId("showData")
                    .tag(TAG)
                    .description("按接口名返回展示数据；只返回启用记录"))
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("api.show-data.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> serve(ServerRequest request) {
        var path = request.pathVariable("path");
        var params = request.exchange().getRequest().getQueryParams();
        return endpointService.resolve(path)
            .switchIfEmpty(Mono.error(ApiException.endpointNotFound(path)))
            .flatMap(endpoint -> assembler.assemble(endpoint, params))
            .flatMap(body -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                // No shared caching: an admin edit must be visible on the next refresh.
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=0, must-revalidate")
                .bodyValue(body))
            .onErrorResume(ApiException.class, error -> ServerResponse
                .status(error.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(error.getBody()))
            .onErrorResume(error -> {
                log.error("Failed to serve show-data endpoint {}", path, error);
                return ServerResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(java.util.Map.of("error", "internal_error",
                        "message", "加载展示数据失败"));
            });
    }
}