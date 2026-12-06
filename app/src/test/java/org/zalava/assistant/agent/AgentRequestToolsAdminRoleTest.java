package org.zalava.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.zalava.capabilities.discovery.application.DynamicToolActivationPolicy;
import org.zalava.capabilities.discovery.application.port.in.RegisteredToolCallbacks;
import org.zalava.capabilities.discovery.application.port.in.RemoteCapabilityDiscovery;
import org.zalava.capabilities.discovery.application.port.in.ToolDiscovery;
import org.zalava.identity.accounts.domain.AccountRole;

class AgentRequestToolsAdminRoleTest {

  @Test
  void exposesAdminBootstrapToolsOnlyToAdministratorRole() {
    Object sharedTool = new Object();
    Object adminTool = new Object();
    ToolDiscovery discovery = mock(ToolDiscovery.class);
    when(discovery.search("hello", AgentRequestTools.MAX_ZALAVA_TOOL_CANDIDATES))
        .thenReturn(List.of());
    @SuppressWarnings("unchecked")
    RegisteredToolCallbacks<Object> callbacks = mock(RegisteredToolCallbacks.class);
    when(callbacks.callbacks()).thenReturn(List.of());

    AgentRequestTools tools =
        new AgentRequestTools(
            List.of(sharedTool),
            List.of(adminTool),
            discovery,
            callbacks,
            List.of(),
            RemoteCapabilityDiscovery.noop(),
            new PolicyFilteredToolSearch(null, new DynamicToolActivationPolicy(), false),
            new DynamicToolActivationPolicy());

    assertThat(tools.resolve("c1", "hello", AccountRole.ADMIN).tools())
        .contains(sharedTool, adminTool);
    assertThat(tools.resolve("c1", " ", AccountRole.ADMIN).tools())
        .containsExactly(sharedTool, adminTool);

    assertThat(tools.resolve("c1", "hello", AccountRole.MEMBER).tools())
        .contains(sharedTool)
        .doesNotContain(adminTool);
    assertThat(tools.resolve("c1", " ", AccountRole.MEMBER).tools())
        .containsExactly(sharedTool)
        .doesNotContain(adminTool);

    assertThat(tools.resolve("c1", "hello", null).tools())
        .contains(sharedTool)
        .doesNotContain(adminTool);
    assertThat(tools.resolve("c1", null, null).tools())
        .containsExactly(sharedTool)
        .doesNotContain(adminTool);
  }
}
