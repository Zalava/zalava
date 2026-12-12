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
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-context MockMvc security and contract tests for A2UI-PROT-01 trusted surfaces: HTTP/CSRF
 * enforcement, ADMIN-only authorization, cross-actor token denial, single-use replay rejection,
 * forged action/module rejection, validation errors, secret preservation/exclusion, role
 * revocation, and direct JTE page rendering without a configured LLM provider.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TrustedSurfaceControllerTest.FixtureModuleConfig.class)
class TrustedSurfaceControllerTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "surface-admin-" + UUID.randomUUID();
  private static final String FIXTURE_MODULE_ID = "a2ui-prototype-fixture";
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired private MockMvc mvc;
  @Autowired private AccountLifecycle accounts;
  @Autowired private FileSystemModuleConfigurationStore configurationStore;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "SurfaceAdminPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void enforcesAdminAuthorizationCsrfTokenBindingReplayValidationSecretsAndDirectPage()
      throws Exception {
    String adminLogin = "surface-active-admin-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "ActiveAdminPass-456");

    String memberLogin = "surface-member-" + UUID.randomUUID();
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "MemberPass-456");

    String secondAdminLogin = "surface-admin-2-" + UUID.randomUUID();
    var secondAdmin = accounts.create(secondAdminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(secondAdmin.id(), "TempPass-123", "SecondAdminPass-456");

    // 1. Member is forbidden from both API and direct JTE page
    mvc.perform(
            get("/api/surfaces/modules/" + FIXTURE_MODULE_ID + "/configuration")
                .with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/modules/" + FIXTURE_MODULE_ID + "/configure-surface")
                .with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());

    // 2. Unknown module returns 404
    mvc.perform(
            get("/api/surfaces/modules/non-existent-module/configuration")
                .with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isNotFound());

    // 3. Direct JTE page works with NO LLM provider configured
    mvc.perform(
            get("/modules/" + FIXTURE_MODULE_ID + "/configure-surface")
                .with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("zalava-surface-root", FIXTURE_MODULE_ID));

    // 4. Admin loads A2UI 1.0 deterministic surface envelope
    String loadBody =
        mvc.perform(
                get("/api/surfaces/modules/" + FIXTURE_MODULE_ID + "/configuration")
                    .with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.protocolVersion").value("1.0"))
            .andExpect(jsonPath("$.catalogId").value("https://zalava.org/catalog/v1"))
            .andExpect(jsonPath("$.messages[0].createSurface.surfaceId").isNotEmpty())
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].component")
                    .value("ZalavaModuleConfigForm"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    JsonNode root = JSON.readTree(loadBody);
    String surfaceId = root.path("surfaceId").asString();
    JsonNode comp = root.path("messages").get(1).path("updateComponents").path("components").get(0);
    String actionToken = comp.path("actionToken").asString();
    assertThat(actionToken).isNotBlank();

    // 5. Missing CSRF is rejected
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            surfaceId,
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "save_module_configuration",
                            "actionToken",
                            actionToken,
                            "values",
                            Map.of(
                                "endpoint",
                                "https://fixture.test",
                                "retryLimit",
                                "3",
                                "apiTokenRef",
                                "tok-ref"),
                            "replacementSecrets",
                            Map.of("apiTokenRef", "super-secret-value")))))
        .andExpect(status().isForbidden());

    // 6. Cross-user token use (secondAdmin using BOOTSTRAP_ADMIN's token) is forbidden
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(secondAdminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            surfaceId,
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "save_module_configuration",
                            "actionToken",
                            actionToken,
                            "values",
                            Map.of(
                                "endpoint",
                                "https://evil.test",
                                "retryLimit",
                                "1",
                                "apiTokenRef",
                                "tok-ref"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isForbidden());

    // 7. Forged actionId is rejected with 409 Conflict
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            surfaceId,
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "delete_all_modules",
                            "actionToken",
                            actionToken,
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // 8. Invalid field value returns 400 with fieldErrors and rotates to a fresh token
    String invalidResp =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                surfaceId,
                                "moduleId",
                                FIXTURE_MODULE_ID,
                                "actionId",
                                "save_module_configuration",
                                "actionToken",
                                actionToken,
                                "values",
                                Map.of(
                                    "endpoint",
                                    "https://fixture.test",
                                    "retryLimit",
                                    "not-a-number",
                                    "apiTokenRef",
                                    "tok-ref"),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors.retryLimit").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();

    // 9. Replaying the already-consumed actionToken is rejected with 409 Conflict
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            surfaceId,
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "save_module_configuration",
                            "actionToken",
                            actionToken,
                            "values",
                            Map.of(
                                "endpoint",
                                "https://fixture.test",
                                "retryLimit",
                                "3",
                                "apiTokenRef",
                                "tok-ref"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // 10. Valid submit with rotated token saves configuration & secret without echoing raw secret
    String rotatedToken =
        JSON.readTree(invalidResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asString();
    String saveBody =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                surfaceId,
                                "moduleId",
                                FIXTURE_MODULE_ID,
                                "actionId",
                                "save_module_configuration",
                                "actionToken",
                                rotatedToken,
                                "values",
                                Map.of(
                                    "endpoint",
                                    "https://fixture.test",
                                    "retryLimit",
                                    "5",
                                    "apiTokenRef",
                                    "tok-ref"),
                                "replacementSecrets",
                                Map.of("apiTokenRef", "never-echo-secret-999")))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(saveBody).doesNotContain("never-echo-secret-999");
    assertThat(
            configurationStore
                .secrets(FIXTURE_MODULE_ID)
                .resolve("tok-ref")
                .or(() -> configurationStore.candidateSecrets(FIXTURE_MODULE_ID).resolve("tok-ref"))
                .map(String::new))
        .contains("never-echo-secret-999");

    // 10b. Staged candidate exposes candidatePresent + discardActionToken; discarding clears
    // candidate
    configurationStore.saveCandidate(
        new ModuleConfigurationSnapshot(
            FIXTURE_MODULE_ID,
            "1.0.0",
            "schema-hash",
            Map.of("endpoint", "https://staged.test", "retryLimit", 2, "apiTokenRef", "tok-ref"),
            Map.of("apiTokenRef", "tok-ref")),
        Map.of("tok-ref", "never-echo-secret-999"));
    assertThat(configurationStore.candidate(FIXTURE_MODULE_ID)).isPresent();
    String reloadWithCandidate =
        mvc.perform(
                get("/api/surfaces/modules/" + FIXTURE_MODULE_ID + "/configuration")
                    .with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].candidatePresent")
                    .value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode candidateRoot = JSON.readTree(reloadWithCandidate);
    String discardToken =
        candidateRoot
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("discardActionToken")
            .asString();
    assertThat(discardToken).isNotBlank();

    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            candidateRoot.path("surfaceId").asString(),
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "discard_module_configuration",
                            "actionToken",
                            discardToken,
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SAVED"))
        .andExpect(
            jsonPath("$.surface.messages[1].updateComponents.components[0].candidatePresent")
                .value(false));
    assertThat(configurationStore.candidate(FIXTURE_MODULE_ID)).isEmpty();

    // 11. Role revocation: demoting secondAdmin to MEMBER revokes access
    String secondLoad =
        mvc.perform(
                get("/api/surfaces/modules/" + FIXTURE_MODULE_ID + "/configuration")
                    .with(user(secondAdminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode secondRoot = JSON.readTree(secondLoad);
    String secondToken =
        secondRoot
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asString();
    accounts.setRole(secondAdmin.id(), AccountRole.MEMBER);
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(secondAdminLogin).roles("MEMBER"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            secondRoot.path("surfaceId").asString(),
                            "moduleId",
                            FIXTURE_MODULE_ID,
                            "actionId",
                            "save_module_configuration",
                            "actionToken",
                            secondToken,
                            "values",
                            Map.of(
                                "endpoint",
                                "https://revoked.test",
                                "retryLimit",
                                "2",
                                "apiTokenRef",
                                "tok-ref"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isForbidden());
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-a2ui-surface-test-");
      Files.writeString(root.resolve("AGENT.md"), "A2UI prototype test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class FixtureModuleConfig {
    @Bean
    ZalavaModule a2uiPrototypeFixtureModule() {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              FIXTURE_MODULE_ID, "1.0.0", "A2UI Fixture Module", "Disposable prototype module");
        }

        @Override
        public ModuleConfigurationDescriptor configuration() {
          return new ModuleConfigurationDescriptor(
              Map.of(
                  "type",
                  "object",
                  "required",
                  List.of("endpoint", "retryLimit"),
                  "properties",
                  Map.of(
                      "endpoint",
                      Map.of("type", "string", "title", "Service endpoint"),
                      "retryLimit",
                      Map.of("type", "integer", "title", "Retry limit"),
                      "apiTokenRef",
                      Map.of(
                          "type",
                          "string",
                          "title",
                          "API token reference",
                          "x-secret-reference",
                          true)),
                  "additionalProperties",
                  false));
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of();
        }
      };
    }
  }
}
