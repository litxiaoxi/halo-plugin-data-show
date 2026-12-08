package cn.litx.showdata.theme;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.model.IModel;
import org.thymeleaf.processor.element.IElementModelStructureHandler;
import reactor.core.publisher.Mono;
import run.halo.app.theme.dialect.TemplateHeadProcessor;

/**
 * Injects first-screen show-data into the theme {@code <head>}.
 *
 * <p>This hook covers both standard single pages/posts (rendered through Halo's finder) and
 * AI page builder pages (rendered through its own {@code PageRenderer}); the latter never
 * goes through {@code ReactiveSinglePageContentHandler}.</p>
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
public class ShowDataHeadProcessor implements TemplateHeadProcessor {

    private final PageContentResolver contentResolver;
    private final ShowDataPayloadService payloadService;

    @Override
    public Mono<Void> process(ITemplateContext context, IModel model,
        IElementModelStructureHandler structureHandler) {
        return contentResolver.resolve(context)
            .flatMap(payloadService::buildPayload)
            .doOnNext(json -> appendPayload(context, model, json))
            .onErrorResume(error -> {
                log.warn("Failed to inject show-data payload into theme head: {}",
                    error.toString());
                return Mono.empty();
            })
            .then();
    }

    private static void appendPayload(ITemplateContext context, IModel model, String json) {
        var factory = context.getModelFactory();
        model.add(factory.createText(
            "\n<script type=\"application/json\" id=\"" + ShowDataPayloadService.PAYLOAD_ID
                + "\">" + json + "</script>\n"));
    }
}