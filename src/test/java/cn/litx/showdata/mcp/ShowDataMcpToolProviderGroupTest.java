package cn.litx.showdata.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import cn.litx.showdata.extension.ShowGroup;
import cn.litx.showdata.extension.ShowType;
import cn.litx.showdata.service.ApiException;
import cn.litx.showdata.service.EndpointService;
import cn.litx.showdata.service.EndpointWriteService;
import cn.litx.showdata.service.GroupService;
import cn.litx.showdata.service.GroupWriteService;
import cn.litx.showdata.service.RecordService;
import cn.litx.showdata.service.RecordValidator;
import cn.litx.showdata.service.ReferenceService;
import cn.litx.showdata.service.ResponseAssembler;
import cn.litx.showdata.service.TypeService;
import cn.litx.showdata.service.TypeWriteService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolResult;

@ExtendWith(MockitoExtension.class)
class ShowDataMcpToolProviderGroupTest {

    @Mock
    private TypeService typeService;
    @Mock
    private TypeWriteService typeWriteService;
    @Mock
    private GroupService groupService;
    @Mock
    private GroupWriteService groupWriteService;
    @Mock
    private RecordService recordService;
    @Mock
    private EndpointService endpointService;
    @Mock
    private EndpointWriteService endpointWriteService;
    @Mock
    private RecordValidator recordValidator;
    @Mock
    private ReferenceService referenceService;
    @Mock
    private ResponseAssembler responseAssembler;
    @Mock
    private ReactiveExtensionClient client;

    @InjectMocks
    private ShowDataMcpToolProvider provider;

    @Test
    void listGroupsSortsByOrderTreatingNullAs100AndCountsTypes() {
        when(groupService.listAll()).thenReturn(Flux.just(
            group("g-nav", "导航", null),
            group("g-video", "视频", 20),
            group("g-article", "文章", 10)));
        when(typeService.listAll()).thenReturn(Flux.just(
            type("type-video", "video", "视频", "视频"),
            type("type-clip", "clip", "短片", "视频"),
            type("type-nav", "nav", "导航", "导航")));

        var result = invoke("list_groups", Map.of());

        assertThat(result.error()).isFalse();
        assertThat(result.structuredContent().get("total")).isEqualTo(3);
        var groups = groupsOf(result);
        assertThat(groups).extracting(item -> item.get("displayName"))
            .containsExactly("文章", "视频", "导航");
        assertThat(groups).extracting(item -> item.get("typeCount"))
            .containsExactly(0, 2, 1);
        assertThat(groups).extracting(item -> item.get("order"))
            .containsExactly(10, 20, 100);
    }

    @Test
    void getGroupLooksUpByMetadataNameAndListsAssignedTypes() {
        when(groupService.listAll()).thenReturn(Flux.just(group("g-nav", "导航", 5)));
        when(typeService.listAll()).thenReturn(Flux.just(
            type("type-nav", "nav", "导航", "导航"),
            type("type-other", "other", "其他", "文章")));

        var result = invoke("get_group", Map.of("group", "g-nav"));

        assertThat(result.error()).isFalse();
        var body = result.structuredContent();
        assertThat(body.get("displayName")).isEqualTo("导航");
        assertThat(body.get("typeCount")).isEqualTo(1);
        var types = (List<Map<String, Object>>) body.get("types");
        assertThat(types).singleElement()
            .satisfies(item -> {
                assertThat(item.get("slug")).isEqualTo("nav");
                assertThat(item.get("displayName")).isEqualTo("导航");
            });
    }

    @Test
    void getGroupFailsWhenGroupDoesNotExist() {
        when(groupService.listAll()).thenReturn(Flux.empty());

        var result = invoke("get_group", Map.of("group", "不存在"));

        assertThat(result.error()).isTrue();
        assertThat(result.textContent()).contains("分组不存在");
    }

    @Test
    void createGroupForwardsSpecAndGeneratesMetadataName() {
        when(groupWriteService.create(any()))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(typeService.listAll()).thenReturn(Flux.empty());

        var result = invoke("create_group", Map.of(
            "displayName", "导航",
            "description", "主导航",
            "order", 20));

        assertThat(result.error()).isFalse();
        assertThat(result.structuredContent().get("displayName")).isEqualTo("导航");
        assertThat(result.structuredContent().get("order")).isEqualTo(20);
        assertThat(result.structuredContent().get("typeCount")).isEqualTo(0);

        var captor = ArgumentCaptor.forClass(ShowGroup.class);
        verify(groupWriteService).create(captor.capture());
        var saved = captor.getValue();
        assertThat(saved.getMetadata().getName()).startsWith("group-");
        assertThat(saved.getSpec().getDisplayName()).isEqualTo("导航");
        assertThat(saved.getSpec().getDescription()).isEqualTo("主导航");
        assertThat(saved.getSpec().getOrder()).isEqualTo(20);
    }

    @Test
    void createGroupRejectsBlankDisplayNameBeforeWriting() {
        var result = invoke("create_group", Map.of("displayName", " "));

        assertThat(result.error()).isTrue();
        assertThat(result.textContent()).contains("displayName");
        verifyNoInteractions(groupWriteService);
    }

    @Test
    void updateGroupRenamesAndClearsNullableFields() {
        var existing = group("g-nav", "导航", 5);
        existing.getSpec().setDescription("旧说明");
        when(groupService.listAll()).thenReturn(Flux.just(existing));
        when(groupWriteService.update(eq("g-nav"), any()))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(1)));
        when(typeService.listAll()).thenReturn(Flux.empty());

        var args = new HashMap<String, Object>();
        args.put("group", "导航");
        args.put("displayName", "导航栏");
        args.put("description", null);
        args.put("order", null);
        var result = invoke("update_group", args);

        assertThat(result.error()).isFalse();
        assertThat(result.structuredContent().get("displayName")).isEqualTo("导航栏");
        assertThat(result.structuredContent().get("order")).isEqualTo(100);

        var captor = ArgumentCaptor.forClass(ShowGroup.class);
        verify(groupWriteService).update(eq("g-nav"), captor.capture());
        var updated = captor.getValue();
        assertThat(updated.getSpec().getDisplayName()).isEqualTo("导航栏");
        assertThat(updated.getSpec().getDescription()).isNull();
        assertThat(updated.getSpec().getOrder()).isNull();
    }

    @Test
    void updateGroupFailsWhenGroupDoesNotExist() {
        when(groupService.listAll()).thenReturn(Flux.empty());

        var result = invoke("update_group", Map.of("group", "不存在", "displayName", "新名字"));

        assertThat(result.error()).isTrue();
        assertThat(result.textContent()).contains("分组不存在");
        verifyNoInteractions(groupWriteService);
    }

    @Test
    void schemasAllowExplicitNullForFieldsThatSupportClearing() {
        var tools = provider.tools().collectList().block();
        assertThat(toolType(tools, "update_group", "description"))
            .containsExactly("string", "null");
        assertThat(toolType(tools, "update_group", "order"))
            .containsExactly("integer", "null");
        assertThat(toolType(tools, "create_group", "description"))
            .containsExactly("string", "null");
        assertThat(toolType(tools, "update_type", "description"))
            .containsExactly("string", "null");
        assertThat(toolType(tools, "update_type", "maxRecords"))
            .containsExactly("integer", "null");
    }

    @SuppressWarnings("unchecked")
    private static List<String> toolType(
        List<run.halo.mcpserver.api.McpToolDefinition> tools, String toolName, String property) {
        var definition = tools.stream()
            .filter(tool -> toolName.equals(tool.name()))
            .findFirst()
            .orElseThrow();
        var properties = (Map<String, Object>) definition.inputSchema().get("properties");
        var schema = (Map<String, Object>) properties.get(property);
        var anyOf = (List<Map<String, Object>>) schema.get("anyOf");
        return anyOf.stream().map(option -> (String) option.get("type")).toList();
    }

    @Test
    void deleteGroupDelegatesToWriteService() {
        when(groupService.listAll()).thenReturn(Flux.just(group("g-nav", "导航", null)));
        when(groupWriteService.delete("g-nav")).thenReturn(Mono.empty());

        var result = invoke("delete_group", Map.of("group", "导航"));

        assertThat(result.error()).isFalse();
        assertThat(result.structuredContent().get("deleted")).isEqualTo(true);
        assertThat(result.structuredContent().get("displayName")).isEqualTo("导航");
        verify(groupWriteService).delete("g-nav");
    }

    @Test
    void deleteGroupReportsConflictWhileTypesStillUseIt() {
        when(groupService.listAll()).thenReturn(Flux.just(group("g-nav", "导航", null)));
        when(groupWriteService.delete("g-nav")).thenReturn(Mono.error(
            ApiException.resourceInUse("分组仍被类型使用，无法删除", Map.of("types", 2))));

        var result = invoke("delete_group", Map.of("group", "g-nav"));

        assertThat(result.error()).isTrue();
        assertThat(result.textContent()).contains("分组仍被类型使用");
    }

    private McpToolResult invoke(String toolName, Map<String, Object> arguments) {
        var definition = provider.tools().collectList().block().stream()
            .filter(tool -> toolName.equals(tool.name()))
            .findFirst()
            .orElseThrow();
        return definition.handler()
            .execute(new McpToolInvocation(toolName, arguments))
            .block();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> groupsOf(McpToolResult result) {
        return (List<Map<String, Object>>) result.structuredContent().get("groups");
    }

    private static ShowGroup group(String name, String displayName, Integer order) {
        var group = new ShowGroup();
        var metadata = new Metadata();
        metadata.setName(name);
        group.setMetadata(metadata);
        var spec = new ShowGroup.Spec();
        spec.setDisplayName(displayName);
        spec.setOrder(order);
        group.setSpec(spec);
        return group;
    }

    private static ShowType type(String name, String slug, String displayName, String group) {
        var type = new ShowType();
        var metadata = new Metadata();
        metadata.setName(name);
        type.setMetadata(metadata);
        var spec = new ShowType.Spec();
        spec.setSlug(slug);
        spec.setDisplayName(displayName);
        spec.setGroup(group);
        type.setSpec(spec);
        return type;
    }
}