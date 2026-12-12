package org.zalava.web.surface;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-context MockMvc tests for MGMT-CHAT-04 surface discovery catalog, module list & lifecycle
 * surface, and role/permission editor surface.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ManagementSurfaceControllerTest.MgmtSurfaceFixtureConfig.class)
class ManagementSurfaceControllerTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "mgmt4-boot-" + UUID.randomUUID();
  private static final String FIXTURE_MODULE_ID = "mgmt4-fixture";
  private static final String FIXTURE_PROVIDER_ID = "mgmt4-provider";
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired private MockMvc mvc;
  @Autowired private AccountLifecycle accounts;
  @Autowired private MemberToolAccess memberToolAccess;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "Mgmt4BootPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void catalogModuleListAndPermissionsSurfacesWorkForAdminsAndBlockMembers() throws Exception {
    String adminLogin = "mgmt4-admin-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "Mgmt4AdminPass-456");

    String memberLogin = "mgmt4-member-" + UUID.randomUUID();
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "Mgmt4MemberPass-456");

    // 1. Member is denied management surfaces and direct pages
    mvc.perform(get("/api/surfaces/catalog").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/surfaces/modules").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/modules/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/zalava/accounts/permissions/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());

    // 2. Admin discovers all 6 management surfaces in catalog
    mvc.perform(get("/api/surfaces/catalog").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.protocolVersion").value("1.0"))
        .andExpect(jsonPath("$.surfaces.length()").value(6));

    // 3. Direct JTE pages render cleanly with no LLM provider configured
    mvc.perform(get("/modules/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"module-list\""));
    mvc.perform(get("/zalava/accounts/permissions/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"role-permissions\""));

    // 4. Module list A2UI 1.0 surface includes fixture module and reports NOT_REQUIRED for
    // non-configurable modules
    String listBody =
        mvc.perform(get("/api/surfaces/modules").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].component")
                    .value("ZalavaModuleListSurface"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(listBody).contains(FIXTURE_MODULE_ID);
    JsonNode listModules =
        JSON.readTree(listBody)
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("modules");
    JsonNode fixtureNode = null;
    for (JsonNode mod : listModules) {
      if (FIXTURE_MODULE_ID.equals(mod.path("moduleId").asString())) {
        fixtureNode = mod;
        break;
      }
    }
    assertThat(fixtureNode).isNotNull();
    assertThat(fixtureNode.path("configurable").asBoolean()).isFalse();
    assertThat(fixtureNode.path("configurationStatus").asString()).isEqualTo("NOT_REQUIRED");

    // 5. Role permissions surface loads and updates member default tool access with single-use
    // token
    String permBody =
        mvc.perform(
                get("/api/surfaces/permissions")
                    .param("moduleId", FIXTURE_MODULE_ID)
                    .with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].component")
                    .value("ZalavaRolePermissionSurface"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode permRoot = JSON.readTree(permBody);
    String permSurfaceId = permRoot.path("surfaceId").asString();
    String toolToken =
        permRoot
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("toolActionToken")
            .asString();

    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            permSurfaceId,
                            "moduleId",
                            "permissions",
                            "actionId",
                            "update_tool_access",
                            "actionToken",
                            toolToken,
                            "values",
                            Map.of(
                                "moduleId", FIXTURE_MODULE_ID,
                                "providerId", FIXTURE_PROVIDER_ID,
                                "toolName", "read_fixture",
                                "allowed", "true",
                                "moduleFilter", FIXTURE_MODULE_ID),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SAVED"));

    assertThat(
            memberToolAccess.allowed(
                member.id().toString(),
                new MemberToolAccess.ToolKey(
                    FIXTURE_MODULE_ID, FIXTURE_PROVIDER_ID, "read_fixture")))
        .isTrue();

    // 6. Replaying consumed toolToken is rejected with 409 Conflict
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            permSurfaceId,
                            "moduleId",
                            "permissions",
                            "actionId",
                            "update_tool_access",
                            "actionToken",
                            toolToken,
                            "values",
                            Map.of(
                                "moduleId",
                                FIXTURE_MODULE_ID,
                                "providerId",
                                FIXTURE_PROVIDER_ID,
                                "toolName",
                                "read_fixture",
                                "allowed",
                                "false"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // 7. Per-person permission overrides and Chat confirmation updates work through
    // UnifiedPermissions
    String personPermBody =
        mvc.perform(
                get("/api/surfaces/permissions")
                    .param("moduleId", FIXTURE_MODULE_ID)
                    .param("subject", member.id().toString())
                    .with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].personSelected").value(true))
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].memberSubject").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode personRoot = JSON.readTree(personPermBody);
    String personSurfaceId = personRoot.path("surfaceId").asText();
    JsonNode personComp =
        personRoot.path("messages").get(1).path("updateComponents").path("components").get(0);
    String denyToolResp =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                personSurfaceId,
                                "moduleId",
                                "permissions",
                                "actionId",
                                "update_tool_access",
                                "actionToken",
                                personComp.path("toolActionToken").asText(),
                                "values",
                                Map.of(
                                    "moduleId",
                                    FIXTURE_MODULE_ID,
                                    "providerId",
                                    FIXTURE_PROVIDER_ID,
                                    "toolName",
                                    "read_fixture",
                                    "decision",
                                    "DENY",
                                    "subject",
                                    member.id().toString(),
                                    "moduleFilter",
                                    FIXTURE_MODULE_ID),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(
            memberToolAccess.allowed(
                member.id().toString(),
                new MemberToolAccess.ToolKey(
                    FIXTURE_MODULE_ID, FIXTURE_PROVIDER_ID, "read_fixture")))
        .isFalse();

    String confToken =
        JSON.readTree(denyToolResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("confirmationActionToken")
            .asText();
    var confirmation =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                personSurfaceId,
                                "moduleId",
                                "permissions",
                                "actionId",
                                "update_tool_confirmation",
                                "actionToken",
                                confToken,
                                "values",
                                Map.of(
                                    "moduleId",
                                    FIXTURE_MODULE_ID,
                                    "providerId",
                                    FIXTURE_PROVIDER_ID,
                                    "toolName",
                                    "read_fixture",
                                    "choice",
                                    "REQUIRE",
                                    "subject",
                                    member.id().toString(),
                                    "moduleFilter",
                                    FIXTURE_MODULE_ID),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andExpect(
                jsonPath(
                        "$.surface.messages[1].updateComponents.components[0].tools[0].confirmationChoice")
                    .value("REQUIRE"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    var confirmationComponent =
        JSON.readTree(confirmation)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0);
    var changes =
        List.of(
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_tool_access",
                FIXTURE_MODULE_ID,
                FIXTURE_PROVIDER_ID,
                "read_fixture",
                "INHERIT",
                "ALLOW"),
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_tool_confirmation",
                FIXTURE_MODULE_ID,
                FIXTURE_PROVIDER_ID,
                "read_fixture",
                "REQUIRE",
                "INHERIT"));
    var batch =
        permissionBatch(
            adminLogin, personSurfaceId, confirmationComponent, member.id().toString(), changes);
    var stale =
        mvc.perform(batch)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Permissions changed; reload and try again"))
            .andReturn();
    mvc.perform(batch).andExpect(status().isConflict());

    assertThat(
            memberToolAccess.allowed(
                member.id().toString(),
                new MemberToolAccess.ToolKey(
                    FIXTURE_MODULE_ID, FIXTURE_PROVIDER_ID, "read_fixture")))
        .isFalse();
    var refreshed =
        permissionComponent(
            JSON.readTree(stale.getResponse().getContentAsString()).path("surface"));
    var corrected =
        List.of(
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_tool_access",
                FIXTURE_MODULE_ID,
                FIXTURE_PROVIDER_ID,
                "read_fixture",
                "DENY",
                "ALLOW"),
            changes.get(1));
    var saved =
        mvc.perform(
                permissionBatch(
                    adminLogin, personSurfaceId, refreshed, member.id().toString(), corrected))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.message").value("Permissions saved."))
            .andExpect(
                jsonPath(
                        "$.surface.messages[1].updateComponents.components[0].tools[0].confirmationChoice")
                    .value("INHERIT"))
            .andReturn();
    assertThat(
            memberToolAccess.allowed(
                member.id().toString(),
                new MemberToolAccess.ToolKey(
                    FIXTURE_MODULE_ID, FIXTURE_PROVIDER_ID, "read_fixture")))
        .isTrue();

    var savedComponent =
        permissionComponent(
            JSON.readTree(saved.getResponse().getContentAsString()).path("surface"));
    var empty =
        mvc.perform(
                permissionBatch(
                    adminLogin, personSurfaceId, savedComponent, member.id().toString(), List.of()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Select at least one permission change."))
            .andReturn();
    var emptyComponent =
        permissionComponent(
            JSON.readTree(empty.getResponse().getContentAsString()).path("surface"));
    mvc.perform(
            permissionBatch(
                adminLogin,
                personSurfaceId,
                emptyComponent,
                UUID.randomUUID().toString(),
                corrected))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/surfaces/permissions")
                .with(user(adminLogin).roles("ADMIN"))
                .param("subject", UUID.randomUUID().toString()))
        .andExpect(status().isNotFound());
  }

  @Test
  void directPagesLifecycleAndValidationBranchesWork() throws Exception {
    String suffix = UUID.randomUUID().toString();
    String adminLogin = "mgmt4-admin2-" + suffix;
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "AdminPass123!");
    String memberLogin = "mgmt4-member2-" + suffix;
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "MemberPass123!");

    // Direct JTE surface host pages render for admin and block members
    mvc.perform(get("/modules/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk());
    mvc.perform(get("/zalava/accounts/permissions/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk());
    mvc.perform(get("/modules/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());

    // Unknown actionId is rejected with 409
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            "s1",
                            "moduleId",
                            "modules",
                            "actionId",
                            "unknown_action",
                            "actionToken",
                            "bad-token",
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // Member action submission is forbidden
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(memberLogin).roles("MEMBER"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            "s1",
                            "moduleId",
                            "modules",
                            "actionId",
                            "module_lifecycle",
                            "actionToken",
                            "bad-token",
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isForbidden());

    // Lifecycle surface: valid start command, invalid command -> 400, unknown module -> 404
    String modBody =
        mvc.perform(get("/api/surfaces/modules").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode modRoot = JSON.readTree(modBody);
    String modSurfaceId = modRoot.path("surfaceId").asText();
    String modToken =
        modRoot
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asText();

    // Bundled module lifecycle control returns clean 400 error instead of 500
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            modSurfaceId,
                            "moduleId",
                            "modules",
                            "actionId",
                            "module_lifecycle",
                            "actionToken",
                            modToken,
                            "values",
                            Map.of("moduleId", FIXTURE_MODULE_ID, "command", "start"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Fresh token for unknown lifecycle command -> 400
    String modBody1b =
        mvc.perform(get("/api/surfaces/modules").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode modRoot1b = JSON.readTree(modBody1b);
    String nextToken =
        modRoot1b
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asText();

    // Unknown lifecycle command returns 400
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            modRoot1b.path("surfaceId").asText(),
                            "moduleId",
                            "modules",
                            "actionId",
                            "module_lifecycle",
                            "actionToken",
                            nextToken,
                            "values",
                            Map.of("moduleId", FIXTURE_MODULE_ID, "command", "bogus"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Fresh token for unknown module -> 404
    String modBody2 =
        mvc.perform(get("/api/surfaces/modules").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode modRoot2 = JSON.readTree(modBody2);
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            modRoot2.path("surfaceId").asText(),
                            "moduleId",
                            "modules",
                            "actionId",
                            "module_lifecycle",
                            "actionToken",
                            modRoot2
                                .path("messages")
                                .get(1)
                                .path("updateComponents")
                                .path("components")
                                .get(0)
                                .path("actionToken")
                                .asText(),
                            "values",
                            Map.of("moduleId", "missing-mod", "command", "stop"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isNotFound());

    // Permissions missing tool/page params -> 400
    String permBody =
        mvc.perform(get("/api/surfaces/permissions").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode permRoot = JSON.readTree(permBody);
    String permSurfaceId = permRoot.path("surfaceId").asText();
    JsonNode permComp =
        permRoot.path("messages").get(1).path("updateComponents").path("components").get(0);
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            permSurfaceId,
                            "moduleId",
                            "permissions",
                            "actionId",
                            "update_tool_access",
                            "actionToken",
                            permComp.path("toolActionToken").asText(),
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            permSurfaceId,
                            "moduleId",
                            "permissions",
                            "actionId",
                            "update_page_access",
                            "actionToken",
                            permComp.path("pageActionToken").asText(),
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void rejectsMalformedPermissionBatchesAndMissingPages() throws Exception {
    String login = "batch-errors-" + UUID.randomUUID();
    var admin = accounts.create(login, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "AdminPass123!");
    var edits =
        List.of(
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "invalid", FIXTURE_MODULE_ID, FIXTURE_PROVIDER_ID, "read_fixture", "DENY", "ALLOW"),
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_tool_access", FIXTURE_MODULE_ID, "", "read_fixture", "DENY", "ALLOW"),
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_page_access", FIXTURE_MODULE_ID, "", "missing", "DENY", "ALLOW"),
            new ModuleConfigurationSurfaceService.PermissionEdit(
                "update_tool_access", "", FIXTURE_PROVIDER_ID, "read_fixture", "DENY", "ALLOW"));
    for (var edit : edits) {
      var body =
          mvc.perform(get("/api/surfaces/permissions").with(user(login).roles("ADMIN")))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      var envelope = JSON.readTree(body);
      mvc.perform(
              permissionBatch(
                  login,
                  envelope.path("surfaceId").asText(),
                  permissionComponent(envelope),
                  "member",
                  List.of(edit)))
          .andExpect(status().isBadRequest());
    }
  }

  private static JsonNode permissionComponent(JsonNode envelope) {
    return envelope.path("messages").get(1).path("updateComponents").path("components").get(0);
  }

  private static MockHttpServletRequestBuilder permissionBatch(
      String admin,
      String surfaceId,
      JsonNode component,
      String subject,
      List<ModuleConfigurationSurfaceService.PermissionEdit> edits) {
    return post("/api/surfaces/actions")
        .with(user(admin).roles("ADMIN"))
        .with(csrf())
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            JSON.writeValueAsString(
                Map.of(
                    "surfaceId",
                    surfaceId,
                    "moduleId",
                    "permissions",
                    "actionId",
                    "save_permissions",
                    "actionToken",
                    component.path("batchActionToken").asText(),
                    "values",
                    Map.of("subject", subject, "moduleFilter", FIXTURE_MODULE_ID),
                    "permissionEdits",
                    edits)));
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-mgmt4-surface-test-");
      Files.writeString(root.resolve("AGENT.md"), "MGMT-CHAT-04 test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class MgmtSurfaceFixtureConfig {
    @Bean
    ZalavaModule mgmt4FixtureModule() {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              FIXTURE_MODULE_ID, "1.0.0", "MGMT4 Fixture", "Fixture module for MGMT-CHAT-04");
        }

        @Override
        public ModuleConfigurationDescriptor configuration() {
          return new ModuleConfigurationDescriptor(
              Map.of("type", "object", "properties", Map.of()));
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of(
              new ProviderFactory() {
                @Override
                public ProviderFactoryDescriptor descriptor() {
                  return new ProviderFactoryDescriptor(
                      FIXTURE_PROVIDER_ID,
                      FIXTURE_MODULE_ID,
                      "test",
                      "MGMT4 Provider",
                      "Fixture provider");
                }

                @Override
                public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
                  return List.of(
                      new ZalavaProvider() {
                        @Override
                        public ProviderDescriptor descriptor() {
                          return new ProviderDescriptor(
                              FIXTURE_PROVIDER_ID,
                              FIXTURE_MODULE_ID,
                              "test",
                              "MGMT4 Provider",
                              "Fixture provider",
                              "1.0.0",
                              null,
                              List.of("zalava_backed"),
                              Map.of("workspace", "fixture"));
                        }

                        @Override
                        public ProviderCapabilities capabilities() {
                          return ProviderCapabilities.toolsOnly();
                        }

                        @Override
                        public List<ZalavaToolDescriptor> listTools() {
                          return List.of(
                              new ZalavaToolDescriptor("read_fixture", "Read fixture data", false));
                        }
                      });
                }
              });
        }
      };
    }
  }
}
