package cn.litx.showdata.mcp;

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
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Contributes Show Data tools to Halo's MCP Server when it is installed.
 *
 * <p>The condition uses a class name string because the MCP API is compile-only
 * and absent from this plugin's runtime classpath when MCP Server is not
 * installed.</p>
 */
@Configuration
@ConditionalOnClass(name = "run.halo.mcpserver.api.McpToolProvider")
public class ShowDataMcpConfiguration {

    @Bean
    ShowDataMcpToolProvider showDataMcpToolProvider(
        TypeService typeService,
        TypeWriteService typeWriteService,
        GroupService groupService,
        GroupWriteService groupWriteService,
        RecordService recordService,
        EndpointService endpointService,
        EndpointWriteService endpointWriteService,
        RecordValidator recordValidator,
        ReferenceService referenceService,
        ResponseAssembler responseAssembler,
        ReactiveExtensionClient client
    ) {
        return new ShowDataMcpToolProvider(
            typeService,
            typeWriteService,
            groupService,
            groupWriteService,
            recordService,
            endpointService,
            endpointWriteService,
            recordValidator,
            referenceService,
            responseAssembler,
            client
        );
    }
}