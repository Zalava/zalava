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
import java.util.concurrent.atomic.AtomicInteger;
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
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-context MockMvc tests for MGMT-CHAT-05 opt-in module declarative surfaces: discovery, access
 * policy enforcement, deterministic A2UI 1.0 rendering, single-use action tokens, replay rejection,
 * and validation/rejection handling.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ModuleDeclarativeSurfaceControllerTest.DeclarativeSurfaceFixtureConfig.class)
class ModuleDeclarativeSurfaceControllerTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "mgmt5-boot-" + UUID.randomUUID();
  private static final String MODULE_ID = "mgmt5-fixture";
  private static final String SURFACE_ID = "diagnostics";
  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired private MockMvc mvc;
  @Autowired private AccountLifecycle accounts;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", WORKSPACE::toString);
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "Mgmt5BootPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void moduleDeclarativeSurfaceDiscoversRendersExecutesActionsAndRejectsReplays() throws Exception {
    String suffix = UUID.randomUUID().toString();
    String adminLogin = "mgmt5-admin-" + suffix;
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "Mgmt5AdminPass-456");

    String memberLogin = "mgmt5-member-" + suffix;
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "Mgmt5MemberPass-456");

    // 1. Member is forbidden from ADMIN_ONLY module surface and direct page
    mvc.perform(
            get("/api/surfaces/modules/" + MODULE_ID + "/declared/" + SURFACE_ID)
                .with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/modules/" + MODULE_ID + "/surfaces/" + SURFACE_ID)
                .with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());

    // 2. Admin discovers the module surface in catalog and opens direct JTE page without LLM
    mvc.perform(get("/api/surfaces/catalog").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("module-declarative:" + MODULE_ID + ":" + SURFACE_ID));

    mvc.perform(
            get("/modules/" + MODULE_ID + "/surfaces/" + SURFACE_ID)
                .with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"module-declarative\""));

    // 3. Unknown module surface returns 404
    mvc.perform(
            get("/api/surfaces/modules/" + MODULE_ID + "/declared/missing")
                .with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isNotFound());

    // 4. Admin loads A2UI 1.0 envelope and invokes declared action
    String body =
        mvc.perform(
                get("/api/surfaces/modules/" + MODULE_ID + "/declared/" + SURFACE_ID)
                    .with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.protocolVersion").value("1.0"))
            .andExpect(
                jsonPath("$.messages[1].updateComponents.components[0].component")
                    .value("ZalavaModuleDeclarativeSurface"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode root = JSON.readTree(body);
    String instanceSurfaceId = root.path("surfaceId").asText();
    String token =
        root.path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asText();

    String actionResp =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                instanceSurfaceId,
                                "moduleId",
                                MODULE_ID,
                                "actionId",
                                "module_declarative_action",
                                "actionToken",
                                token,
                                "values",
                                Map.of(
                                    "_moduleId",
                                    MODULE_ID,
                                    "_declaredSurfaceId",
                                    SURFACE_ID,
                                    "_declaredActionId",
                                    "ping",
                                    "target",
                                    "cache"),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // 5. Replaying consumed token -> 409 Conflict
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            instanceSurfaceId,
                            "moduleId",
                            MODULE_ID,
                            "actionId",
                            "module_declarative_action",
                            "actionToken",
                            token,
                            "values",
                            Map.of(
                                "_moduleId",
                                MODULE_ID,
                                "_declaredSurfaceId",
                                SURFACE_ID,
                                "_declaredActionId",
                                "ping"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // 6. Undeclared actionId with fresh token -> 400 Bad Request
    String freshToken =
        JSON.readTree(actionResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("actionToken")
            .asText();
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            instanceSurfaceId,
                            "moduleId",
                            MODULE_ID,
                            "actionId",
                            "module_declarative_action",
                            "actionToken",
                            freshToken,
                            "values",
                            Map.of(
                                "_moduleId",
                                MODULE_ID,
                                "_declaredSurfaceId",
                                SURFACE_ID,
                                "_declaredActionId",
                                "undeclared"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // 7. Missing required metadata -> 400 Bad Request
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            instanceSurfaceId,
                            "moduleId",
                            MODULE_ID,
                            "actionId",
                            "module_declarative_action",
                            "actionToken",
                            "any",
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-mgmt5-surface-test-");
      Files.writeString(root.resolve("AGENT.md"), "MGMT-CHAT-05 test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class DeclarativeSurfaceFixtureConfig {
    @Bean
    ZalavaModule mgmt5FixtureModule() {
      AtomicInteger counter = new AtomicInteger(0);
      SurfaceDescriptor descriptor =
          new SurfaceDescriptor(
              SURFACE_ID,
              SurfaceApiVersion.V1,
              "Fixture diagnostics",
              "Declarative diagnostics surface from fixture module",
              SurfaceAccessPolicy.ADMIN_ONLY,
              List.of(new SurfaceActionDescriptor("ping", "Run check", false, false)));
      ZalavaSurfaceExtension extension =
          new ZalavaSurfaceExtension() {
            @Override
            public SurfaceDescriptor descriptor() {
              return descriptor;
            }

            @Override
            public SurfaceSnapshot render(InvocationContext context) {
              return buildSnapshot(counter.get(), "");
            }

            @Override
            public SurfaceActionResult handleAction(SurfaceActionRequest request) {
              int next = counter.incrementAndGet();
              String msg = "Completed check #" + next;
              return SurfaceActionResult.accepted(msg, buildSnapshot(next, msg));
            }

            private SurfaceSnapshot buildSnapshot(int runs, String status) {
              return SurfaceSnapshot.builder(descriptor)
                  .summary("Checks run: " + runs)
                  .statusMessage(status)
                  .addSection(
                      SurfaceSection.itemList(
                          "Health checks",
                          List.of(
                              SurfaceItem.actionable(
                                  "cache",
                                  "Cache connectivity",
                                  "Verifies fixture module cache",
                                  "Runs: " + runs,
                                  "ping",
                                  "Run check",
                                  Map.of("target", "cache")))))
                  .build();
            }
          };

      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              MODULE_ID, "1.0.0", "MGMT5 Fixture", "Fixture module for MGMT-CHAT-05");
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          return List.of();
        }

        @Override
        public List<ZalavaSurfaceExtension> surfaceExtensions() {
          return List.of(extension);
        }
      };
    }
  }
}
