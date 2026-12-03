package cn.litx.showdata.endpoint;

import cn.litx.showdata.extension.ShowRecord;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.ReferenceService;
import cn.litx.showdata.service.RecordValidator;
import cn.litx.showdata.util.Names;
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
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Validating write path for records.
 *
 * <p>The standard CRUD API stays read-only for editors (see the role template), so
 * key/type/reference validation and delete protection cannot be bypassed.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShowDataConsoleEndpoint implements CustomEndpoint {

    private static final String TAG = "ShowDataConsole";

    private final ReactiveExtensionClient client;
    private final RecordValidator validator;
    private final ReferenceService referenceService;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return SpringdocRouteBuilder.route()
            .POST("/records", this::create, builder -> builder.operationId("createRecord")
                .tag(TAG).description("新建记录（含校验）"))
            .PUT("/records/{name}", this::update, builder -> builder.operationId("updateRecord")
                .tag(TAG).description("更新记录（含校验）"))
            .DELETE("/records/{name}", this::delete,
                builder -> builder.operationId("deleteRecord")
                    .tag(TAG).description("删除记录（含引用保护）"))
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("console.api.show-data.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> create(ServerRequest request) {
        return request.bodyToMono(ShowRecord.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(record -> {
                var metadata = record.getMetadata();
                if (metadata == null) {
                    metadata = new Metadata();
                    record.setMetadata(metadata);
                }
                if (metadata.getName() == null || metadata.getName().isBlank()) {
                    metadata.setName(Names.recordName());
                }
                return validator.validate(record, null);
            })
            .flatMap(client::create)
            .flatMap(saved -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(saved))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> update(ServerRequest request) {
        var name = request.pathVariable("name");
        return request.bodyToMono(ShowRecord.class)
            .switchIfEmpty(Mono.error(ApiException.validation("请求体不能为空", null)))
            .flatMap(record -> {
                var metadata = record.getMetadata();
                if (metadata == null) {
                    metadata = new Metadata();
                    record.setMetadata(metadata);
                }
                metadata.setName(name);
                return client.fetch(ShowRecord.class, name)
                    .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                        "record_not_found", "记录不存在", Map.of("name", name))))
                    .flatMap(old -> {
                        if (record.getSpec() == null) {
                            return Mono.error(ApiException.validation("请求体缺少 spec", null));
                        }
                        var oldType = old.getSpec().getTypeSlug();
                        var requestedType = record.getSpec().getTypeSlug();
                        if (requestedType == null || requestedType.isBlank()) {
                            record.getSpec().setTypeSlug(oldType);
                        } else if (!requestedType.equals(oldType)) {
                            return Mono.error(ApiException.validation(
                                "不能修改记录所属类型",
                                Map.of("typeSlug", requestedType, "current", oldType)));
                        }
                        return validator.validate(record, old)
                            .flatMap(client::update);
                    });
            })
            .flatMap(updated -> ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON).bodyValue(updated))
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> delete(ServerRequest request) {
        var name = request.pathVariable("name");
        return client.fetch(ShowRecord.class, name)
            .switchIfEmpty(Mono.error(new ApiException(HttpStatus.NOT_FOUND,
                "record_not_found", "记录不存在", Map.of("name", name))))
            .flatMap(record -> {
                var typeSlug = record.getSpec().getTypeSlug();
                return referenceService.countReferences(typeSlug, name)
                    .flatMap(count -> {
                        if (count > 0) {
                            return Mono.error(ApiException.resourceInUse(
                                "记录被其他数据引用，无法删除",
                                Map.of("records", count, "name", name)));
                        }
                        return client.delete(record);
                    });
            })
            .flatMap(deleted -> ServerResponse.noContent().build())
            .onErrorResume(this::handleError);
    }

    private Mono<ServerResponse> handleError(Throwable throwable) {
        if (throwable instanceof ApiException error) {
            return ServerResponse.status(error.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(error.getBody());
        }
        if (isBadRequestBody(throwable)) {
            return ServerResponse.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("error", "invalid_body",
                    "message", "请求体不是合法 JSON 或字段类型不正确"));
        }
        log.error("Show data console write failed", throwable);
        return ServerResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("error", "internal_error", "message", "保存失败"));
    }

    /**
     * Spring may load the exception class through a different classloader than
     * the plugin, so match by class name instead of {@code instanceof}.
     */
    private boolean isBadRequestBody(Throwable throwable) {
        for (var current = throwable; current != null; current = current.getCause()) {
            var name = current.getClass().getName();
            if ("org.springframework.web.server.ServerWebInputException".equals(name)
                || "org.springframework.core.codec.DecodingException".equals(name)) {
                return true;
            }
        }
        return false;
    }
}