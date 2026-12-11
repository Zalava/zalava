package org.zalava.identity.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.support.SecureZalavaComponentTest;

@SecureZalavaComponentTest
class AccountManagementComponentTest {
  private static final String ADMIN = "account-management-regression-admin";
  private static final String PASSWORD = "ComponentPassword-123";
  @Autowired MockMvc mockMvc;
  @Autowired AccountLifecycle accounts;

  @BeforeEach
  void prepareAdministrator() {
    var admin =
        accounts
            .findByLoginName(ADMIN)
            .orElseGet(() -> accounts.create(ADMIN, PASSWORD, AccountRole.ADMIN));
    if (admin.passwordChangeRequired()) {
      accounts.changePassword(admin.id(), PASSWORD, "ChangedComponentPassword-123");
    }
  }

  @Test
  void renderedDisableAndEnableFormsPersistTheirIntendedAccountState() throws Exception {
    String login = "form-member-" + UUID.randomUUID();
    var member = accounts.create(login, PASSWORD, AccountRole.MEMBER);
    assertThat(managementHtml())
        .contains("data-zalava-surface-mount=\"true\"", "data-surface-kind=\"accounts\"");
    for (boolean expected : new boolean[] {false, true}) {
      String envelope =
          mockMvc
              .perform(get("/api/surfaces/accounts").with(user(ADMIN).roles("ADMIN")))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      var root = new tools.jackson.databind.ObjectMapper().readTree(envelope);
      String surfaceId = root.path("surfaceId").asText();
      String statusToken =
          root.path("messages")
              .get(1)
              .path("updateComponents")
              .path("components")
              .get(0)
              .path("statusActionToken")
              .asText();
      mockMvc
          .perform(
              post("/api/surfaces/actions")
                  .with(user(ADMIN).roles("ADMIN"))
                  .with(csrf())
                  .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                  .content(
                      new tools.jackson.databind.ObjectMapper()
                          .writeValueAsString(
                              java.util.Map.of(
                                  "surfaceId",
                                  surfaceId,
                                  "moduleId",
                                  "accounts",
                                  "actionId",
                                  "update_account_status",
                                  "actionToken",
                                  statusToken,
                                  "values",
                                  java.util.Map.of(
                                      "accountId", member.id().value().toString(),
                                      "enabled", String.valueOf(expected)),
                                  "replacementSecrets",
                                  java.util.Map.of()))))
          .andExpect(status().isOk());
      assertThat(accounts.findById(member.id()).orElseThrow().enabled()).isEqualTo(expected);
    }
  }

  @Test
  void duplicateLoginExplainsTheFieldAndRetainsSafeInputsWithoutPassword() throws Exception {
    String login = "duplicate-member-" + UUID.randomUUID();
    accounts.create(login, PASSWORD, AccountRole.MEMBER);
    var result =
        mockMvc
            .perform(
                post("/zalava/accounts/create")
                    .with(user(ADMIN).roles("ADMIN"))
                    .with(csrf())
                    .param("loginName", login)
                    .param("temporaryPassword", PASSWORD)
                    .param("passwordConfirmation", PASSWORD)
                    .param("role", "MEMBER"))
            .andExpect(status().is3xxRedirection())
            .andReturn();
    String html = redirectedHtml(result);
    assertThat(html)
        .contains("Login name is already in use", "value=\"" + login + "\"")
        .doesNotContain(PASSWORD);
    assertThat(result.getFlashMap().values().toString()).doesNotContain(PASSWORD);
  }

  @Test
  void successfulCreationConfirmsTheAction() throws Exception {
    String login = "created-member-" + UUID.randomUUID();
    var result =
        mockMvc
            .perform(
                post("/zalava/accounts/create")
                    .with(user(ADMIN).roles("ADMIN"))
                    .with(csrf())
                    .param("loginName", login)
                    .param("temporaryPassword", PASSWORD)
                    .param("passwordConfirmation", PASSWORD)
                    .param("role", "MEMBER"))
            .andExpect(status().is3xxRedirection())
            .andReturn();
    String html = redirectedHtml(result);
    assertThat(html).contains("Account created", "role=\"status\"");
  }

  @Test
  void accountManagementUsesSharedNavigationAndReadableStates() throws Exception {
    assertThat(managementHtml())
        .contains("/zalava-ui.css", "Zalava navigation", "data-surface-kind=\"accounts\"")
        .doesNotContain("Return to Zalava Control", "<td>true</td>", "<td>ADMIN</td>");
    String surfaceJson =
        mockMvc
            .perform(get("/api/surfaces/accounts").with(user(ADMIN).roles("ADMIN")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(surfaceJson).contains("\"role\":\"ADMIN\"", "\"enabled\":true");
  }

  @Test
  void memberCanDiscoverPersonalPasswordEntryWithoutAdministratorSettings() throws Exception {
    String login = "personal-member-" + UUID.randomUUID();
    var member = accounts.create(login, PASSWORD, AccountRole.MEMBER);
    accounts.changePassword(member.id(), PASSWORD, "ChangedComponentPassword-123");
    String html =
        mockMvc
            .perform(get("/memory").with(user(login).roles("MEMBER")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(html)
        .contains("href=\"/account/password\"", "My account")
        .doesNotContain("href=\"/settings\"");
  }

  @Test
  void servletErrorsOfferSafeBrandedRecoveryWithoutExceptionDetails() throws Exception {
    for (int code : new int[] {400, 403, 404, 500}) {
      String html =
          mockMvc
              .perform(
                  get("/error")
                      .accept("text/html")
                      .with(
                          request -> {
                            request.setDispatcherType(DispatcherType.ERROR);
                            return request;
                          })
                      .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, code)
                      .requestAttr(RequestDispatcher.ERROR_MESSAGE, "private-source-secret")
                      .requestAttr(
                          RequestDispatcher.ERROR_EXCEPTION,
                          new IllegalStateException("private-source-secret")))
              .andExpect(status().is(code))
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(html)
          .contains("/zalava-ui.css", "Return to Chat")
          .doesNotContain("Whitelabel", "private-source-secret");
    }
  }

  private String redirectedHtml(MvcResult result) throws Exception {
    var request = get(result.getResponse().getRedirectedUrl()).with(user(ADMIN).roles("ADMIN"));
    if (!result.getFlashMap().isEmpty()) request.flashAttrs(result.getFlashMap());
    return mockMvc
        .perform(request)
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private String managementHtml() throws Exception {
    return mockMvc
        .perform(get("/zalava/accounts").with(user(ADMIN).roles("ADMIN")))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }
}
