package org.zalava.capabilities.management;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.assistant.agent.application.port.out.AgentToolSelector;
import org.zalava.capabilities.management.adapter.in.agent.ManagementInspectionAgentTools;
import org.zalava.capabilities.management.adapter.in.agent.ManagementWriteAgentTools;
import org.zalava.capabilities.selfknowledge.adapter.in.agent.SelfKnowledgeAgentTools;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class ManagementChatComponentTest {

  private static final Path WORKSPACE = workspace();
  private static final String ADMIN_LOGIN = "mgmt-admin-" + UUID.randomUUID();
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired private AgentToolSelector toolSelector;
  @Autowired private ActorExecutionContext actors;
  @Autowired private AccountLifecycle accounts;
  @Autowired private SelfKnowledgeAgentTools selfKnowledgeTools;
  @Autowired private ManagementInspectionAgentTools managementTools;
  @Autowired private ManagementWriteAgentTools managementWriteTools;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> ADMIN_LOGIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "MgmtAdminPassword-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void roleFiltersToolExposureAndExecutionAcrossAdminAndMember() throws Exception {
    Account admin =
        accounts.create("mgmt-admin-" + UUID.randomUUID(), "AdminPass-123", AccountRole.ADMIN);
    Account member =
        accounts.create("mgmt-member-" + UUID.randomUUID(), "MemberPass-123", AccountRole.MEMBER);

    List<String> adminToolNames =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> extractToolNames(toolSelector.select("c-admin", "what can zalava do").tools()));
    assertThat(adminToolNames)
        .contains(
            "capabilities_search",
            "capabilities_get",
            "capabilities_documentation",
            "capabilities_catalog_suggest",
            "management_modules_list",
            "management_modules_inspect",
            "management_modules_configuration",
            "management_roles_inspect",
            "management_permissions_suggest",
            "management_modules_install",
            "management_modules_configure",
            "management_modules_lifecycle",
            "management_permissions_tool_access",
            "management_permissions_page_access");

    List<String> memberToolNames =
        actors.call(
            new Actor(member.id()),
            AccountRole.MEMBER,
            () -> extractToolNames(toolSelector.select("c-member", "what can zalava do").tools()));
    assertThat(memberToolNames)
        .contains(
            "capabilities_search",
            "capabilities_get",
            "capabilities_documentation",
            "capabilities_catalog_suggest")
        .noneMatch(name -> name.startsWith("management_"));

    String memberDenied =
        actors.call(
            new Actor(member.id()), AccountRole.MEMBER, () -> managementTools.listModules(false));
    assertThat(JSON.readTree(memberDenied).get("status").asText()).isEqualTo("UNAUTHORIZED");

    String memberCapabilities =
        actors.call(
            new Actor(member.id()), AccountRole.MEMBER, () -> selfKnowledgeTools.search("chat", 5));
    JsonNode memberCapsJson = JSON.readTree(memberCapabilities);
    assertThat(memberCapsJson.get("status").asText()).isEqualTo("OK");
    assertThat(memberCapsJson.get("capabilities").toString()).contains("core:chat");

    String adminRoles =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> managementTools.inspectRolesAndPermissions(null));
    JsonNode rolesJson = JSON.readTree(adminRoles);
    assertThat(rolesJson.get("status").asText()).isEqualTo("OK");
    assertThat(rolesJson.get("rolesAndPermissions").get("roles")).hasSize(2);
  }

  private static List<String> extractToolNames(List<Object> tools) {
    List<String> names = new ArrayList<>();
    for (Object tool : tools) {
      if (tool instanceof ToolCallback callback) {
        names.add(callback.getToolDefinition().name());
      } else if (tool instanceof ToolCallbackProvider provider) {
        for (ToolCallback callback : provider.getToolCallbacks()) {
          names.add(callback.getToolDefinition().name());
        }
      }
    }
    return names;
  }

  private static Path workspace() {
    try {
      return Files.createTempDirectory("zalava-mgmt-chat-component-");
    } catch (IOException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
