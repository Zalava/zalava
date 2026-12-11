package org.zalava.web.surface;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.support.SecureZalavaComponentTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-context MockMvc tests for A2UI-MGMT-01 progressive management surfaces: user accounts,
 * actor-scoped jobs overview, and runtime operations overview.
 */
@SecureZalavaComponentTest
class ProgressiveManagementSurfaceControllerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Autowired private MockMvc mvc;
  @Autowired private AccountLifecycle accounts;

  @Test
  void accountsJobsAndOperationsSurfacesEnforceAuthorizationAndPersistAccountChanges()
      throws Exception {
    String suffix = UUID.randomUUID().toString();
    String adminLogin = "a2ui-admin-" + suffix;
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "MgmtAdminPass-456");

    String memberLogin = "a2ui-member-" + suffix;
    var member = accounts.create(memberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempPass-123", "MgmtMemberPass-456");

    // 1. Member is forbidden from admin-only surfaces & pages, but allowed actor-scoped jobs
    mvc.perform(get("/api/surfaces/accounts").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/surfaces/operations").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/zalava/accounts/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/monitoring/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isForbidden());

    mvc.perform(get("/jobs/surface").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"jobs-overview\""));
    mvc.perform(get("/api/surfaces/jobs").with(user(memberLogin).roles("MEMBER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.protocolVersion").value("1.0"))
        .andExpect(
            jsonPath("$.messages[1].updateComponents.components[0].component")
                .value("ZalavaJobsSurface"));

    // 2. Admin direct pages render cleanly with no LLM provider configured
    mvc.perform(get("/zalava/accounts/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"accounts\""));
    mvc.perform(get("/monitoring/surface").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .contains("data-surface-kind=\"operations-overview\""));

    // 3. Operations overview returns providers and documented native screens
    mvc.perform(get("/api/surfaces/operations").with(user(adminLogin).roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.messages[1].updateComponents.components[0].component")
                .value("ZalavaOperationsSurface"))
        .andExpect(
            jsonPath("$.messages[1].updateComponents.components[0].nativeScreens.length()")
                .value(4));

    // 4. Accounts surface load, role promotion, disable/enable, self-guard & replay rejection
    String accountsBody =
        mvc.perform(get("/api/surfaces/accounts").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode root = JSON.readTree(accountsBody);
    String surfaceId = root.path("surfaceId").asText();
    JsonNode comp = root.path("messages").get(1).path("updateComponents").path("components").get(0);
    String roleToken = comp.path("roleActionToken").asText();
    String statusToken = comp.path("statusActionToken").asText();

    // Promote member -> ADMIN
    String promotedResp =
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
                                "accounts",
                                "actionId",
                                "update_account_role",
                                "actionToken",
                                roleToken,
                                "values",
                                Map.of("accountId", member.id().toString(), "role", "ADMIN"),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(accounts.findById(member.id()).orElseThrow().role()).isEqualTo(AccountRole.ADMIN);

    // Replaying consumed roleToken -> 409 Conflict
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
                            "accounts",
                            "actionId",
                            "update_account_role",
                            "actionToken",
                            roleToken,
                            "values",
                            Map.of("accountId", member.id().toString(), "role", "MEMBER"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // Self-disable is blocked with 400 Bad Request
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
                            "accounts",
                            "actionId",
                            "update_account_status",
                            "actionToken",
                            statusToken,
                            "values",
                            Map.of("accountId", admin.id().toString(), "enabled", "false"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Disable target member using fresh rotated token from promotedResp
    String freshStatusToken =
        JSON.readTree(promotedResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("statusActionToken")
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
                            surfaceId,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "update_account_status",
                            "actionToken",
                            freshStatusToken,
                            "values",
                            Map.of("accountId", member.id().toString(), "enabled", "false"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SAVED"));
    assertThat(accounts.findById(member.id()).orElseThrow().enabled()).isFalse();

    // 5. Exercise validation, self-demotion, re-enable, and token rejection branches
    String accountsBody2 =
        mvc.perform(get("/api/surfaces/accounts").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode root2 = JSON.readTree(accountsBody2);
    String sid2 = root2.path("surfaceId").asText();
    JsonNode comp2 =
        root2.path("messages").get(1).path("updateComponents").path("components").get(0);

    // Self-demotion -> 400
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            sid2,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "update_account_role",
                            "actionToken",
                            comp2.path("roleActionToken").asText(),
                            "values",
                            Map.of("accountId", admin.id().toString(), "role", "MEMBER"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Re-enable disabled member -> 200
    String reEnableResp =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                sid2,
                                "moduleId",
                                "accounts",
                                "actionId",
                                "update_account_status",
                                "actionToken",
                                comp2.path("statusActionToken").asText(),
                                "values",
                                Map.of("accountId", member.id().toString(), "enabled", "true"),
                                "replacementSecrets",
                                Map.of()))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(accounts.findById(member.id()).orElseThrow().enabled()).isTrue();

    JsonNode refreshedComp =
        JSON.readTree(reEnableResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0);

    // Invalid UUID -> 400
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            sid2,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "update_account_status",
                            "actionToken",
                            refreshedComp.path("statusActionToken").asText(),
                            "values",
                            Map.of("accountId", "not-a-uuid", "enabled", "false"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Unsupported role -> 400
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            sid2,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "update_account_role",
                            "actionToken",
                            refreshedComp.path("roleActionToken").asText(),
                            "values",
                            Map.of("accountId", member.id().toString(), "role", "SUPERUSER"),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isBadRequest());

    // Missing accountId & bad status token -> 409
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(adminLogin).roles("ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            sid2,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "update_account_status",
                            "actionToken",
                            "stale-token",
                            "values",
                            Map.of(),
                            "replacementSecrets",
                            Map.of()))))
        .andExpect(status().isConflict());

    // 6. Password reset validation & persistence (secrets never echoed, single-use token rotated)
    String pwSurface =
        mvc.perform(get("/api/surfaces/accounts").with(user(adminLogin).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode pwRoot = JSON.readTree(pwSurface);
    String pwSurfaceId = pwRoot.path("surfaceId").asText();
    String pwToken =
        pwRoot
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("passwordActionToken")
            .asText();
    assertThat(pwToken).isNotBlank();

    // Mismatch returns VALIDATION_FAILED with fresh rotated passwordActionToken and no echoed
    // secret
    String mismatchResp =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                pwSurfaceId,
                                "moduleId",
                                "accounts",
                                "actionId",
                                "reset_account_password",
                                "actionToken",
                                pwToken,
                                "values",
                                Map.of("accountId", member.id().toString()),
                                "replacementSecrets",
                                Map.of(
                                    "temporaryPassword",
                                    "FreshTempSecret-123",
                                    "passwordConfirmation",
                                    "DifferentTempSecret-123")))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.message").value("Passwords do not match"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(mismatchResp).doesNotContain("FreshTempSecret-123", "DifferentTempSecret-123");

    // Real MEMBER cannot invoke password reset (using a non-promoted member & unconsumed token)
    String unpromotedMemberLogin = "a2ui-unpromoted-" + suffix;
    var unpromotedMember =
        accounts.create(unpromotedMemberLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(unpromotedMember.id(), "TempPass-123", "MgmtMemberPass-789");
    String freshPwToken =
        JSON.readTree(mismatchResp)
            .path("surface")
            .path("messages")
            .get(1)
            .path("updateComponents")
            .path("components")
            .get(0)
            .path("passwordActionToken")
            .asText();
    mvc.perform(
            post("/api/surfaces/actions")
                .with(user(unpromotedMemberLogin).roles("MEMBER"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    JSON.writeValueAsString(
                        Map.of(
                            "surfaceId",
                            pwSurfaceId,
                            "moduleId",
                            "accounts",
                            "actionId",
                            "reset_account_password",
                            "actionToken",
                            freshPwToken,
                            "values",
                            Map.of("accountId", member.id().toString()),
                            "replacementSecrets",
                            Map.of(
                                "temporaryPassword",
                                "FreshTempSecret-123",
                                "passwordConfirmation",
                                "FreshTempSecret-123")))))
        .andExpect(status().isForbidden());

    // Valid password reset succeeds with rotated token, flags passwordChangeRequired, never echoes
    // secret
    String resetOk =
        mvc.perform(
                post("/api/surfaces/actions")
                    .with(user(adminLogin).roles("ADMIN"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "surfaceId",
                                pwSurfaceId,
                                "moduleId",
                                "accounts",
                                "actionId",
                                "reset_account_password",
                                "actionToken",
                                freshPwToken,
                                "values",
                                Map.of("accountId", member.id().toString()),
                                "replacementSecrets",
                                Map.of(
                                    "temporaryPassword",
                                    "FreshTempSecret-123",
                                    "passwordConfirmation",
                                    "FreshTempSecret-123")))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("SAVED"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(resetOk).doesNotContain("FreshTempSecret-123");
    assertThat(accounts.findById(member.id()).orElseThrow().passwordChangeRequired()).isTrue();
  }
}
