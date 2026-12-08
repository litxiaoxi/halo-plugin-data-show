package cn.litx.showdata.theme;

import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.EndpointService;
import cn.litx.showdata.service.ResponseAssembler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Builds the first-screen data payload injected into the theme {@code <head>}.
 *
 * <p>Pages declare endpoints with {@code <div data-show-data="showVideos" ...></div>}.
 * Each declared endpoint is resolved through the same enabled/disabled checks as the public
 * API and assembled by {@link ResponseAssembler}, so theme-side output cannot diverge from
 * {@code GET /showData/{path}}.</p>
 *
 * <p>Assembly is bounded: at most {@value #MAX_CONCURRENT_ASSEMBLIES} endpoints run at once,
 * each endpoint has its own timeout, and the whole payload has a page-level deadline. A slow
 * endpoint becomes a {@code _errors} entry instead of dropping every other block on the
 * page.</p>
 */
@Slf4j
@Component
public class ShowDataPayloadService {

    static final String PAYLOAD_ID = "show-data-payload";
    static final String ERROR_KEY = "_errors";

    static final int MAX_MARKERS = 20;
    static final int MAX_CONCURRENT_ASSEMBLIES = 4;
    static final int MAX_PAYLOAD_CHARS = 1_000_000;

    private static final Duration DEFAULT_ASSEMBLY_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_PAGE_TIMEOUT = Duration.ofSeconds(5);
    private static final String MARKER_ATTRIBUTE = "data-show-data";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final EndpointService endpointService;
    private final ResponseAssembler assembler;
    private final Duration assemblyTimeout;
    private final Duration pageTimeout;

    @Autowired
    public ShowDataPayloadService(EndpointService endpointService, ResponseAssembler assembler) {
        this(endpointService, assembler, DEFAULT_ASSEMBLY_TIMEOUT, DEFAULT_PAGE_TIMEOUT);
    }

    /**
     * Visible for tests so timeout behaviour does not need to wait five seconds.
     */
    ShowDataPayloadService(EndpointService endpointService, ResponseAssembler assembler,
        Duration assemblyTimeout, Duration pageTimeout) {
        this.endpointService = endpointService;
        this.assembler = assembler;
        this.assemblyTimeout = assemblyTimeout;
        this.pageTimeout = pageTimeout;
    }

    /**
     * Returns serialized payload JSON, or empty when the page has no markers or the payload
     * cannot be serialized at all. Individual endpoint failures and timeouts stay in
     * {@code _errors} so the remaining blocks still get first-screen data.
     */
    public Mono<String> buildPayload(String html) {
        if (html == null || html.isBlank()
            || !html.toLowerCase(Locale.ROOT).contains(MARKER_ATTRIBUTE)) {
            return Mono.empty();
        }
        var markers = parseMarkers(html);
        if (markers.isEmpty()) {
            return Mono.empty();
        }

        var results = new ConcurrentHashMap<String, MarkerResult>();
        return Flux.fromIterable(markers)
            .flatMapSequential(marker -> assemble(marker)
                .doOnNext(result -> results.put(marker.path(), result)),
                MAX_CONCURRENT_ASSEMBLIES)
            .then(Mono.defer(() -> Mono.just(snapshot(markers, results))))
            // Page-level safety net: never hold the theme head longer than the budget.
            // Endpoints still running are reported as timeout instead of losing the payload.
            .timeout(pageTimeout,
                Mono.defer(() -> Mono.just(snapshot(markers, results))))
            .map(this::toPayload)
            .map(this::serialize)
            .onErrorResume(error -> {
                log.warn("Failed to build show-data payload for theme page: {}",
                    error.toString());
                return Mono.empty();
            });
    }

    private static List<MarkerResult> snapshot(List<Marker> markers,
        Map<String, MarkerResult> results) {
        return markers.stream()
            .map(marker -> results.getOrDefault(marker.path(),
                new MarkerResult(marker.path(), null, "timeout")))
            .toList();
    }

    List<Marker> parseMarkers(String html) {
        var markers = new LinkedHashMap<String, Marker>();
        for (Element element : Jsoup.parseBodyFragment(html).select("[data-show-data]")) {
            var path = element.attr(MARKER_ATTRIBUTE).trim();
            if (!isValidPath(path)) {
                continue;
            }
            // Endpoint paths are case-insensitive unique; dedupe the same way so
            // SHOWVIDEOS/showVideos cannot be assembled twice.
            var key = path.toLowerCase(Locale.ROOT);
            if (markers.containsKey(key)) {
                continue;
            }
            if (markers.size() >= MAX_MARKERS) {
                log.warn("Too many show-data markers on one page; ignoring the rest");
                break;
            }
            markers.put(key, new Marker(path, markerParams(element)));
        }
        return List.copyOf(markers.values());
    }

    private static boolean isValidPath(String path) {
        return path != null && path.matches("[A-Za-z0-9-]{1,200}");
    }

    private static MultiValueMap<String, String> markerParams(Element element) {
        var params = new LinkedMultiValueMap<String, String>();
        addInt(params, "limit", element.attr("data-limit"), 1);
        addInt(params, "offset", element.attr("data-offset"), 0);
        addString(params, "sort", element.attr("data-sort"));
        addString(params, "expand", element.attr("data-expand"));
        return params;
    }

    private static void addInt(MultiValueMap<String, String> params, String key, String raw,
        int minimum) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            var value = Integer.parseInt(raw.trim());
            if (value >= minimum) {
                params.add(key, String.valueOf(value));
            }
        } catch (NumberFormatException ignored) {
            // The public endpoint is permissive about bad parameters; ignore them here too.
        }
    }

    private static void addString(MultiValueMap<String, String> params, String key, String raw) {
        if (raw != null && !raw.isBlank()) {
            params.add(key, raw.trim());
        }
    }

    /**
     * Aggregate endpoints read {@code groups.<key>.limit/offset}; a marker-level limit or
     * offset applies to every group. A marker-level sort is passed through and honoured by
     * the assembler for both modes (subject to the endpoint's allowSort).
     */
    private static MultiValueMap<String, String> assemblerParams(ShowEndpoint endpoint,
        MultiValueMap<String, String> params) {
        var spec = endpoint.getSpec();
        if (spec == null || !"aggregate".equals(spec.getMode()) || spec.getGroups() == null) {
            return params;
        }
        var merged = new LinkedMultiValueMap<>(params);
        for (var group : spec.getGroups()) {
            var key = group.getKey();
            if (key == null || key.isBlank()) {
                key = group.getTypeSlug();
            }
            if (key == null || key.isBlank()) {
                continue;
            }
            copyFirst(merged, "limit", "groups." + key + ".limit");
            copyFirst(merged, "offset", "groups." + key + ".offset");
        }
        return merged;
    }

    private static void copyFirst(MultiValueMap<String, String> params, String source,
        String target) {
        if (params.containsKey(target)) {
            return;
        }
        var value = params.getFirst(source);
        if (value != null && !value.isBlank()) {
            params.add(target, value);
        }
    }

    private Mono<MarkerResult> assemble(Marker marker) {
        return endpointService.resolve(marker.path())
            .switchIfEmpty(Mono.error(ApiException.endpointNotFound(marker.path())))
            .flatMap(endpoint -> assembler.assemble(endpoint,
                assemblerParams(endpoint, marker.params())))
            .switchIfEmpty(Mono.error(ApiException.endpointNotFound(marker.path())))
            .timeout(assemblyTimeout)
            .map(body -> new MarkerResult(marker.path(), body, null))
            .onErrorResume(ApiException.class,
                error -> Mono.just(new MarkerResult(marker.path(), null, errorCode(error))))
            .onErrorResume(TimeoutException.class, error -> {
                log.warn("Timed out assembling show-data endpoint {} for theme page",
                    marker.path());
                return Mono.just(new MarkerResult(marker.path(), null, "timeout"));
            })
            .onErrorResume(error -> {
                log.warn("Failed to assemble show-data endpoint {} for theme page",
                    marker.path(), error);
                return Mono.just(new MarkerResult(marker.path(), null, "internal_error"));
            });
    }

    private static String errorCode(ApiException error) {
        var code = error.getBody().get("error");
        return code == null ? "request_failed" : String.valueOf(code);
    }

    private Map<String, Object> toPayload(List<MarkerResult> results) {
        var payload = new LinkedHashMap<String, Object>();
        var errors = new LinkedHashMap<String, String>();
        for (var result : results) {
            if (result.error() == null) {
                payload.put(result.path(), result.body());
            } else {
                errors.put(result.path(), result.error());
            }
        }
        if (!errors.isEmpty()) {
            payload.put(ERROR_KEY, errors);
        }
        return payload;
    }

    private String serialize(Map<String, Object> payload) {
        try {
            var json = writePayload(payload);
            // Drop the largest entries instead of discarding the whole page payload; each
            // dropped endpoint is reported through _errors.
            while (json.length() > MAX_PAYLOAD_CHARS && dropLargest(payload)) {
                json = writePayload(payload);
            }
            if (json.length() > MAX_PAYLOAD_CHARS) {
                throw new IllegalStateException("show-data payload is too large");
            }
            return json;
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Unable to serialize show-data payload", error);
        }
    }

    private static String writePayload(Map<String, Object> payload)
        throws JsonProcessingException {
        // A JSON data block inside <script> must not contain "</script>". Escape before
        // measuring because each "<" grows to the six-character unicode escape.
        return OBJECT_MAPPER.writeValueAsString(payload).replace("<", "\\u003c");
    }

    @SuppressWarnings("unchecked")
    private static boolean dropLargest(Map<String, Object> payload) {
        String largestKey = null;
        var largestSize = -1;
        for (var entry : payload.entrySet()) {
            if (ERROR_KEY.equals(entry.getKey())) {
                continue;
            }
            var size = serializedLength(entry.getValue());
            if (size > largestSize) {
                largestSize = size;
                largestKey = entry.getKey();
            }
        }
        if (largestKey == null) {
            return false;
        }
        payload.remove(largestKey);
        var errors = (Map<String, String>) payload.computeIfAbsent(ERROR_KEY,
            key -> new LinkedHashMap<String, String>());
        errors.put(largestKey, "payload_too_large");
        return true;
    }

    private static int serializedLength(Object value) {
        try {
            return OBJECT_MAPPER.writeValueAsString(value).length();
        } catch (JsonProcessingException error) {
            // Unserializable entries are dropped first; they are also reported as too large.
            return Integer.MAX_VALUE;
        }
    }

    record Marker(String path, MultiValueMap<String, String> params) {
    }

    record MarkerResult(String path, Map<String, Object> body, String error) {
    }
}