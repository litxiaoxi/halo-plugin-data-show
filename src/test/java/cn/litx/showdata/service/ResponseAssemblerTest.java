package cn.litx.showdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.litx.showdata.dto.Paged;
import cn.litx.showdata.extension.GroupDef;
import cn.litx.showdata.extension.ShowEndpoint;
import cn.litx.showdata.extension.ShowType;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.util.LinkedMultiValueMap;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ResponseAssemblerTest {

    @Mock
    RecordService recordService;

    @Mock
    TypeService typeService;

    @InjectMocks
    ResponseAssembler assembler;

    @Test
    void aggregateHonorsGlobalSortWhenAllowed() {
        var endpoint = endpoint(true, null);
        stubRecords();

        var params = new LinkedMultiValueMap<String, String>();
        params.add("sort", "weight.desc");

        StepVerifier.create(assembler.assemble(endpoint, params))
            .expectNextCount(1)
            .verifyComplete();
        assertThat(capturedSort().getOrderFor("spec.weight").getDirection())
            .isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void aggregateIgnoresRequestedSortWhenAllowSortIsFalse() {
        var endpoint = endpoint(false, "weight.asc");
        stubRecords();

        var params = new LinkedMultiValueMap<String, String>();
        params.add("sort", "weight.desc");

        StepVerifier.create(assembler.assemble(endpoint, params))
            .expectNextCount(1)
            .verifyComplete();
        assertThat(capturedSort().getOrderFor("spec.weight").getDirection())
            .isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void aggregateGroupSpecificSortWinsOverGlobalSort() {
        var endpoint = endpoint(true, null);
        stubRecords();

        var params = new LinkedMultiValueMap<String, String>();
        params.add("sort", "weight.asc");
        params.add("groups.music.sort", "weight.desc");

        StepVerifier.create(assembler.assemble(endpoint, params))
            .expectNextCount(1)
            .verifyComplete();
        assertThat(capturedSort().getOrderFor("spec.weight").getDirection())
            .isEqualTo(Sort.Direction.DESC);
    }

    private void stubRecords() {
        when(typeService.find("song")).thenReturn(Mono.just(mock(ShowType.class)));
        when(recordService.listPublicPage(eq("song"), anyInt(), anyInt(), any()))
            .thenReturn(Mono.just(new Paged<>(List.of(), 0, 10, 0)));
    }

    private Sort capturedSort() {
        var captor = ArgumentCaptor.forClass(Sort.class);
        verify(recordService).listPublicPage(eq("song"), anyInt(), anyInt(), captor.capture());
        return captor.getValue();
    }

    private static ShowEndpoint endpoint(boolean allowSort, String defaultSort) {
        var group = new GroupDef();
        group.setKey("music");
        group.setTypeSlug("song");
        var spec = new ShowEndpoint.Spec();
        spec.setMode("aggregate");
        spec.setGroups(List.of(group));
        spec.setAllowSort(allowSort);
        spec.setDefaultSort(defaultSort);
        var endpoint = new ShowEndpoint();
        endpoint.setSpec(spec);
        return endpoint;
    }
}