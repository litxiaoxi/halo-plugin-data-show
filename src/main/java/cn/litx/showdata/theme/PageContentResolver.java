package cn.litx.showdata.theme;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.ITemplateContext;
import reactor.core.publisher.Mono;

/**
 * Resolves the HTML source of the page currently being rendered.
 *
 * <p>AI page builder pages are rendered by its own {@code PageRouter}/{@code PageRenderer},
 * not by Halo's {@code SinglePageConversionService}, so their source is only available as
 * the {@code aiPageBuilder} template variable. Standard single pages and posts expose their
 * rendered content through their model objects.</p>
 *
 * <p>All VO access is reflective so the plugin does not depend on Halo internal VO classes
 * or on ai-page-builder classes.</p>
 */
@Slf4j
@Component
public class PageContentResolver {

    private static final String AI_PAGE_BUILDER_VAR = "aiPageBuilder";
    private static final String SINGLE_PAGE_VAR = "singlePage";
    private static final String POST_VAR = "post";

    /**
     * Per-class method cache. {@link ClassValue} is released together with the class, so a
     * plugin reload (new classloader, same class name) can never hit a stale {@link Method}
     * from the previous classloader, and the old classloader stays collectable.
     */
    private static final ClassValue<Map<String, Optional<Method>>> METHODS = new ClassValue<>() {
        @Override
        protected Map<String, Optional<Method>> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /**
     * Returns the page HTML when the current template is a single page, a post, or an
     * AI page builder page; empty for index/archive/error templates.
     */
    public Mono<String> resolve(ITemplateContext context) {
        var html = invokeString(variable(context, AI_PAGE_BUILDER_VAR), "html");
        if (hasText(html)) {
            return Mono.just(html);
        }

        html = contentString(variable(context, SINGLE_PAGE_VAR));
        if (hasText(html)) {
            return Mono.just(html);
        }

        html = contentString(variable(context, POST_VAR));
        if (hasText(html)) {
            return Mono.just(html);
        }

        return Mono.empty();
    }

    private static Object variable(ITemplateContext context, String name) {
        try {
            return context.getVariable(name);
        } catch (RuntimeException error) {
            // SecureTemplateContext blocks dangerous variables; our names are safe, but
            // never let a theme context detail break page rendering.
            log.debug("Unable to read template variable {}", name, error);
            return null;
        }
    }

    /**
     * Standard VOs expose {@code getContent().getContent()}, but tolerate a future Halo
     * version that returns the HTML string directly.
     */
    private String contentString(Object page) {
        if (page == null) {
            return null;
        }
        var content = invoke(page, "getContent");
        if (content instanceof String html) {
            return html;
        }
        return invokeString(content, "getContent");
    }

    private String invokeString(Object target, String... methodNames) {
        var current = target;
        for (var methodName : methodNames) {
            if (current == null) {
                return null;
            }
            current = invoke(current, methodName);
        }
        return current instanceof String value ? value : null;
    }

    private Object invoke(Object target, String methodName) {
        try {
            var type = target.getClass();
            var method = METHODS.get(type)
                .computeIfAbsent(methodName,
                    name -> Optional.ofNullable(findMethod(type, name)))
                .orElse(null);
            return method == null ? null : method.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException error) {
            log.debug("Unable to read {} from {}", methodName, target.getClass().getName(),
                error);
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String methodName) {
        try {
            return type.getMethod(methodName);
        } catch (NoSuchMethodException error) {
            return null;
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}