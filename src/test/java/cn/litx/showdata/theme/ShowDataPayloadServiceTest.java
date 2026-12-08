package cn.litx.showdata.theme;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import cn.litx.showdata.extension.GroupDef;
import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.EndpointService;
import cn.litx.showdata.service.ResponseAssembler;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.util.MultiValueMap;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ShowDataPayloadServiceTest {

    @Mock
    EndpointService endpointService;

    @Mock
    ResponseAssembler assembler;

    ShowDataPayloadService service;

    @BeforeEach
    void setUp() {
        service = new ShowDataPayloadService(endpointService, assembler,
            Duration.ofMillis(100), Duration.ofSeconds(2));
    }

    @Test
    void noMarkerMeansNoPayload() {
        StepVerifier.create(service.buildPayload("<div class=\"page\"></div>"))
            .verifyComplete();
        verifyNoInteractions(endpointService, assembler);
    }

    @Test
    void passesMarkerParamsAndWrapsBodyUnderPath() {
        var endpoint = mock(ShowEndpoint.class);
        when(endpointService.resolve("showVideos")).thenReturn(Mono.just(endpoint));
        var body = new LinkedHashMap<String, Object>();
        body.put("items", List.of());
        when(assembler.assemble(any(), any())).thenReturn(Mono.just(body));

        var html = "<div data-show-data=\"showVideos\" data-limit=\"12\" data-offset=\"3\" "
            + "data-sort=\"weight.desc\" data-expand=\"author\" hidden></div>";

        StepVerifier.create(service.buildPayload(html))
            .assertNext(json -> {
                assertThat(json).contains("\"showVideos\"");
                assertThat(json).contains("\"items\"");
            })
            .verifyComplete();

        @SuppressWarnings("unchecked")
        var params = ArgumentCaptor.forClass(MultiValueMap.class);
        verify(assembler).assemble(any(ShowEndpoint.class), params.capture());
        assertThat(params.getValue().getFirst("limit")).isEqualTo("12");
        assertThat(params.getValue().getFirst("offset")).isEqualTo("3");
        assertThat(params.getValue().getFirst("sort")).isEqualTo("weight.desc");
        assertThat(params.getValue().getFirst("expand")).isEqualTo("author");
    }

    @Test
    void aggregateMarkerParamsApplyToEveryGroup() {
        var endpoint = mock(ShowEndpoint.class);
        var spec = new ShowEndpoint.Spec();
        spec.setMode("aggregate");
        spec.setGroups(List.of(group("music"), group("video")));
        when(endpoint.getSpec()).thenReturn(spec);
        when(endpointService.resolve("showHome")).thenReturn(Mono.just(endpoint));
        when(assembler.assemble(same(endpoint), any())).thenReturn(Mono.just(new LinkedHashMap<>()));

        var html = "<div data-show-data=\"showHome\" data-limit=\"6\" data-offset=\"2\" "
            + "data-sort=\"weight.desc\" hidden></div>";

        StepVerifier.create(service.buildPayload(html)).expectNextCount(1).verifyComplete();

        @SuppressWarnings("unchecked")
        var params = ArgumentCaptor.forClass(MultiValueMap.class);
        verify(assembler).assemble(same(endpoint), params.capture());
        assertThat(params.getValue().getFirst("groups.music.limit")).isEqualTo("6");
        assertThat(params.getValue().getFirst("groups.music.offset")).isEqualTo("2");
        assertThat(params.getValue().getFirst("groups.video.limit")).isEqualTo("6");
        assertThat(params.getValue().getFirst("groups.video.offset")).isEqualTo("2");
        assertThat(params.getValue().getFirst("sort")).isEqualTo("weight.desc");
    }

    @Test
    void disabledEndpointBecomesErrorWithoutCallingAssembler() {
        when(endpointService.resolve("showVideos")).thenReturn(Mono.empty());

        StepVerifier.create(service.buildPayload(marker("showVideos")))
            .assertNext(json -> {
                assertThat(json).contains("\"_errors\"");
                assertThat(json).contains("\"showVideos\":\"endpoint_not_found\"");
            })
            .verifyComplete();
        verify(assembler, never()).assemble(any(), any());
    }

    @Test
    void apiExceptionBecomesErrorCode() {
        var endpoint = mock(ShowEndpoint.class);
        when(endpointService.resolve("showVideos")).thenReturn(Mono.just(endpoint));
        when(assembler.assemble(any(), any()))
            .thenReturn(Mono.error(ApiException.typeNotFound("video")));

        StepVerifier.create(service.buildPayload(marker("showVideos")))
            .assertNext(json -> assertThat(json).contains("\"type_not_found\""))
            .verifyComplete();
    }

    @Test
    void slowEndpointTimesOutWithoutDroppingOtherBlocks() {
        var slow = mock(ShowEndpoint.class);
        var fast = mock(ShowEndpoint.class);
        when(endpointService.resolve("showSlow")).thenReturn(Mono.just(slow));
        when(endpointService.resolve("showFast")).thenReturn(Mono.just(fast));
        when(assembler.assemble(same(slow), any())).thenReturn(Mono.never());
        when(assembler.assemble(same(fast), any())).thenReturn(Mono.just(new LinkedHashMap<>()));

        StepVerifier.create(service.buildPayload(marker("showSlow") + marker("showFast")))
            .assertNext(json -> {
                assertThat(json).contains("\"showSlow\":\"timeout\"");
                assertThat(json).contains("\"showFast\"");
            })
            .verifyComplete();
    }

    @Test
    void oversizedEndpointIsDroppedAndReportedInsteadOfBlankPayload() {
        var big = mock(ShowEndpoint.class);
        var small = mock(ShowEndpoint.class);
        when(endpointService.resolve("showBig")).thenReturn(Mono.just(big));
        when(endpointService.resolve("showSmall")).thenReturn(Mono.just(small));
        var bigBody = new LinkedHashMap<String, Object>();
        bigBody.put("items", List.of(Map.of("fields",
            Map.of("text", "x".repeat(ShowDataPayloadService.MAX_PAYLOAD_CHARS + 100)))));
        when(assembler.assemble(same(big), any())).thenReturn(Mono.just(bigBody));
        when(assembler.assemble(same(small), any()))
            .thenReturn(Mono.just(new LinkedHashMap<>()));

        StepVerifier.create(service.buildPayload(marker("showBig") + marker("showSmall")))
            .assertNext(json -> {
                assertThat(json).contains("\"showBig\":\"payload_too_large\"");
                assertThat(json).contains("\"showSmall\"");
                assertThat(json.length())
                    .isLessThanOrEqualTo(ShowDataPayloadService.MAX_PAYLOAD_CHARS);
            })
            .verifyComplete();
    }

    @Test
    void escapesScriptClosingSequence() {
        var endpoint = mock(ShowEndpoint.class);
        when(endpointService.resolve("showVideos")).thenReturn(Mono.just(endpoint));
        var body = new LinkedHashMap<String, Object>();
        body.put("items", List.of(Map.of("fields", Map.of("title", "</script><b>"))));
        when(assembler.assemble(any(), any())).thenReturn(Mono.just(body));

        StepVerifier.create(service.buildPayload(marker("showVideos")))
            .assertNext(json -> {
                assertThat(json).doesNotContain("</script>");
                assertThat(json).contains("\\u003c/script>");
            })
            .verifyComplete();
    }

    @Test
    void duplicateMarkersResolveOnce() {
        var endpoint = mock(ShowEndpoint.class);
        when(endpointService.resolve("showVideos")).thenReturn(Mono.just(endpoint));
        when(assembler.assemble(any(), any())).thenReturn(Mono.just(new LinkedHashMap<>()));

        StepVerifier.create(service.buildPayload(marker("showVideos") + marker("showVideos")))
            .expectNextCount(1)
            .verifyComplete();
        verify(assembler, times(1)).assemble(any(), any());
    }

    @Test
    void uppercaseAttributeAndPathDedupeCaseInsensitively() {
        var endpoint = mock(ShowEndpoint.class);
        when(endpointService.resolve("showVideos")).thenReturn(Mono.just(endpoint));
        when(assembler.assemble(any(), any())).thenReturn(Mono.just(new LinkedHashMap<>()));

        var html = "<DIV DATA-SHOW-DATA=\"showVideos\" HIDDEN></DIV>"
            + "<div data-show-data=\"SHOWVIDEOS\" hidden></div>";

        StepVerifier.create(service.buildPayload(html))
            .assertNext(json -> {
                assertThat(json).contains("\"showVideos\"");
                assertThat(json).doesNotContain("\"SHOWVIDEOS\"");
            })
            .verifyComplete();
        verify(assembler, times(1)).assemble(any(), any());
    }

    @Test
    void capsMarkersAtTwenty() {
        var html = new StringBuilder();
        for (var i = 0; i < ShowDataPayloadService.MAX_MARKERS + 5; i++) {
            html.append(marker("show" + i));
        }
        assertThat(service.parseMarkers(html.toString()))
            .hasSize(ShowDataPayloadService.MAX_MARKERS);
    }

    @Test
    void invalidPathsAreIgnored() {
        StepVerifier.create(service.buildPayload(marker("bad path")))
            .verifyComplete();
        verifyNoInteractions(endpointService, assembler);
    }

    private static GroupDef group(String key) {
        var group = new GroupDef();
        group.setKey(key);
        group.setTypeSlug(key);
        return group;
    }

    private static String marker(String path) {
        return "<div data-show-data=\"" + path + "\" hidden></div>";
    }
}