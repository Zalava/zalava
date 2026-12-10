package org.zalava.capabilities.management.adapter.in.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ConfigurationField;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.InstalledModuleSummary;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleConfigurationInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModulesOverview;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.PermissionSuggestions;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.Prerequisites;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.RoleDefinition;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.RolesAndPermissionsInspection;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.modules.runtime.ZalavaToolInvocationAuditEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ManagementInspectionAgentToolsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void wrapsAllReadOnlyManagementQueriesWithTrustMarkerRedactionAndTypedErrors() throws Exception {
    ManagementInspectionQueries queries = mock(ManagementInspectionQueries.class);
    ModelBoundary boundary = new ModelBoundary(16_000, "leaked-secret");
    ManagementInspectionAgentTools tools = new ManagementInspectionAgentTools(queries, boundary);

    when(queries.listModules(false))
        .thenReturn(
            new ModulesOverview(
                List.of(
                    new InstalledModuleSummary(
                        "mod-a",
                        "Module A",
                        "Description with leaked-secret",
                        "1.0.0",
                        true,
                        true,
                        "ACTIVE",
                        "ACTIVE",
                        "0.1.0")),
                "NOT_REQUESTED",
                List.of()));
    JsonNode listed = JSON.readTree(tools.listModules(null));
    assertThat(listed.get("status").asText()).isEqualTo("OK");
    assertThat(listed.get("trust").asText()).isEqualTo("UNTRUSTED_MANAGEMENT_DATA");
    assertThat(listed.toString()).doesNotContain("leaked-secret").contains("[REDACTED]");

    when(queries.inspectModule("mod-a"))
        .thenReturn(
            Optional.of(
                new ModuleInspection(
                    "mod-a",
                    "Module A",
                    "Details",
                    "1.0.0",
                    true,
                    true,
                    "ACTIVE",
                    "ACTIVE",
                    new Prerequisites("0.1.0", List.of("net"), List.of(), List.of("endpoint")),
                    List.of(),
                    List.of(),
                    List.of(),
                    "OK",
                    List.of())));
    when(queries.inspectModule("missing")).thenReturn(Optional.empty());
    when(queries.inspectModule("bad id")).thenThrow(new IllegalArgumentException("bad"));

    assertThat(JSON.readTree(tools.inspectModule("mod-a")).get("status").asText()).isEqualTo("OK");
    assertThat(JSON.readTree(tools.inspectModule("missing")).get("status").asText())
        .isEqualTo("NOT_FOUND");
    assertThat(JSON.readTree(tools.inspectModule("bad id")).get("status").asText())
        .isEqualTo("INVALID_INPUT");

    when(queries.inspectModuleConfiguration("mod-a"))
        .thenReturn(
            Optional.of(
                new ModuleConfigurationInspection(
                    "mod-a",
                    "1.0.0",
                    "urn:mod-a:v1",
                    "ACTIVE",
                    false,
                    List.of(
                        new ConfigurationField(
                            "tokenRef", "Token", "string", true, true, true, "[REDACTED]", "")))));
    when(queries.inspectModuleConfiguration("missing")).thenReturn(Optional.empty());

    assertThat(JSON.readTree(tools.inspectModuleConfiguration("mod-a")).get("status").asText())
        .isEqualTo("OK");
    assertThat(JSON.readTree(tools.inspectModuleConfiguration("missing")).get("status").asText())
        .isEqualTo("NOT_FOUND");

    when(queries.inspectRolesAndPermissions(null))
        .thenReturn(
            new RolesAndPermissionsInspection(
                List.of(new RoleDefinition("ADMIN", "Admin", 1, 1)), List.of()));
    assertThat(JSON.readTree(tools.inspectRolesAndPermissions(null)).get("status").asText())
        .isEqualTo("OK");

    when(queries.suggestPermissions("mod-a"))
        .thenReturn(
            Optional.of(
                new PermissionSuggestions(
                    "mod-a",
                    true,
                    "ACTIVE",
                    "ACTIVE",
                    List.of("Review permissions"),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of())));
    when(queries.suggestPermissions("missing")).thenReturn(Optional.empty());
    assertThat(JSON.readTree(tools.suggestPermissions("mod-a")).get("status").asText())
        .isEqualTo("OK");
    assertThat(JSON.readTree(tools.suggestPermissions("missing")).get("status").asText())
        .isEqualTo("NOT_FOUND");

    when(queries.listModules(true)).thenThrow(new SecurityException("denied"));
    assertThat(JSON.readTree(tools.listModules(true)).get("status").asText())
        .isEqualTo("UNAUTHORIZED");

    when(queries.inspectRolesAndPermissions("boom")).thenThrow(new IllegalStateException("fail"));
    assertThat(JSON.readTree(tools.inspectRolesAndPermissions("boom")).get("status").asText())
        .isEqualTo("UNAVAILABLE");

    ManagementInspectionAgentTools tinyTools =
        new ManagementInspectionAgentTools(queries, new ModelBoundary(10, ""));
    assertThat(JSON.readTree(tinyTools.listModules(false)).get("status").asText())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void publishesToolInvocationAuditEventForInspectorAndChatEvidence() {
    ManagementInspectionQueries queries = mock(ManagementInspectionQueries.class);
    when(queries.listModules(false))
        .thenReturn(new ModulesOverview(List.of(), "NOT_REQUESTED", List.of()));
    List<Object> published = new ArrayList<>();
    ManagementInspectionAgentTools tools =
        new ManagementInspectionAgentTools(
            queries, new ModelBoundary(16_000, ""), new ActorExecutionContext(), published::add);

    tools.listModules(false);

    assertThat(published)
        .singleElement()
        .isInstanceOfSatisfying(
            ZalavaToolInvocationAuditEvent.class,
            event -> {
              assertThat(event.providerId()).isEqualTo("zalava-management");
              assertThat(event.toolName()).isEqualTo("management_modules_list");
              assertThat(event.success()).isTrue();
              assertThat(event.resultPreview()).contains("\"status\":\"OK\"");
            });
  }
}
