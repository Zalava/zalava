package org.zalava.capabilities.management.adapter.in.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.LifecycleAction;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PendingApproval;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PermissionDecision;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ManagementWriteAgentToolsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void returnsPendingApprovalAndTypedErrorsWithRedaction() throws Exception {
    ManagementWriteOperations ops = mock(ManagementWriteOperations.class);
    ModelBoundary boundary = new ModelBoundary(16_000, "secret-xyz");
    ManagementWriteAgentTools tools = new ManagementWriteAgentTools(ops, boundary);

    when(ops.requestInstall("mod-a", "1.0.0"))
        .thenReturn(
            new PendingApproval(
                "req-1", "management_modules_install", "mod-a", "Approve install secret-xyz"));
    JsonNode install = JSON.readTree(tools.requestInstall("mod-a", "1.0.0"));
    assertThat(install.get("status").asText()).isEqualTo("PENDING_APPROVAL");
    assertThat(install.get("approvalRequestId").asText()).isEqualTo("req-1");
    assertThat(install.toString()).doesNotContain("secret-xyz").contains("[REDACTED]");

    when(ops.requestConfigure("mod-a", Map.of("endpoint", "https://example.invalid")))
        .thenReturn(
            new PendingApproval(
                "req-2", "management_modules_configure", "mod-a", "Approve config"));
    assertThat(
            JSON.readTree(
                    tools.requestConfigure("mod-a", Map.of("endpoint", "https://example.invalid")))
                .get("approvalRequestId")
                .asText())
        .isEqualTo("req-2");

    when(ops.requestLifecycle("mod-a", LifecycleAction.DISABLE))
        .thenReturn(
            new PendingApproval(
                "req-3", "management_modules_lifecycle", "mod-a", "Approve disable"));
    assertThat(
            JSON.readTree(tools.requestLifecycle("mod-a", "disable"))
                .get("approvalRequestId")
                .asText())
        .isEqualTo("req-3");

    assertThat(JSON.readTree(tools.requestLifecycle("mod-a", "INVALID")).get("status").asText())
        .isEqualTo("INVALID_INPUT");
    assertThat(JSON.readTree(tools.requestLifecycle("mod-a", " ")).get("status").asText())
        .isEqualTo("INVALID_INPUT");

    when(ops.requestInstall("mod-denied", "1.0.0")).thenThrow(new SecurityException("denied"));
    assertThat(JSON.readTree(tools.requestInstall("mod-denied", "1.0.0")).get("status").asText())
        .isEqualTo("UNAUTHORIZED");

    when(ops.requestInstall("mod-err", "1.0.0")).thenThrow(new IllegalStateException("boom"));
    assertThat(JSON.readTree(tools.requestInstall("mod-err", "1.0.0")).get("status").asText())
        .isEqualTo("UNAVAILABLE");

    when(ops.requestToolAccess(
            "mod-a", "prov-a", "read", "MEMBER_DEFAULT", PermissionDecision.ALLOW))
        .thenReturn(
            new PendingApproval(
                "req-4", "management_permissions_tool_access", "mod-a", "Approve tool"));
    assertThat(
            JSON.readTree(
                    tools.requestToolAccess("mod-a", "prov-a", "read", "MEMBER_DEFAULT", "allow"))
                .get("approvalRequestId")
                .asText())
        .isEqualTo("req-4");

    when(ops.requestPageAccess("mod-a", "home", "member-1", PermissionDecision.DENY))
        .thenReturn(
            new PendingApproval(
                "req-5", "management_permissions_page_access", "mod-a", "Approve page"));
    assertThat(
            JSON.readTree(tools.requestPageAccess("mod-a", "home", "member-1", "deny"))
                .get("approvalRequestId")
                .asText())
        .isEqualTo("req-5");

    assertThat(
            JSON.readTree(
                    tools.requestToolAccess("mod-a", "prov-a", "read", "MEMBER_DEFAULT", "BOGUS"))
                .get("status")
                .asText())
        .isEqualTo("INVALID_INPUT");
    assertThat(
            JSON.readTree(tools.requestPageAccess("mod-a", "home", "member-1", " "))
                .get("status")
                .asText())
        .isEqualTo("INVALID_INPUT");
  }
}
