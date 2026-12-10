package org.zalava.web.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.support.BrowserZalavaAcceptanceTest;

/**
 * Real-browser acceptance for the product Memory screen: an administrator proposes a durable
 * memory, approves it, inspects it, edits it, sees the edit persist across a reload, and deletes
 * it, all through the real server-rendered product shell and the real filesystem memory store.
 */
@BrowserZalavaAcceptanceTest
class BrowserMemoryAcceptanceTest {
  private static final String LOGIN = "memory-management-" + UUID.randomUUID();
  private static final String PASSWORD = "MemoryManagementPassword-123";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;

  @BeforeEach
  void prepareAdmin() {
    accounts
        .findByLoginName(LOGIN)
        .orElseGet(() -> accounts.create(LOGIN, PASSWORD, AccountRole.ADMIN));
  }

  @Test
  void directlySavesEditsAndDeletesAMemory() {
    try (Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signIn(page);

      page.navigate(baseUrl() + "/memory");
      page.locator("#proposal-text").fill("browser durable fact");
      page.locator("[data-action=save-memory]").click();
      assertThat(page.locator("[data-memory-proposal]").count()).isZero();
      page.locator("[data-memory-entry]").waitFor();
      assertThat(page.locator("[data-memory-entry]").first().innerText())
          .contains("browser durable fact");

      page.locator("[data-memory-entry] a").first().click();
      page.locator("[data-memory-detail]").waitFor();
      page.locator("#memory-text").fill("browser edited fact");
      page.locator("[data-action=save]").click();
      page.getByText("browser edited fact").first().waitFor();

      page.reload();
      assertThat(page.locator("body").innerText()).contains("browser edited fact");
      assertThat(page.locator("[data-memory-updated]").count()).isEqualTo(1);

      page.navigate(baseUrl() + "/memory");
      page.locator("[data-memory-entry] [data-action=delete]").first().click();
      page.locator("[data-memory-entry] [data-action=confirm-delete]").first().click();
      page.locator("[data-memory-entry]")
          .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED));

      page.reload();
      assertThat(page.locator("[data-memory-entry]").count()).isZero();
      assertThat(page.locator("body").innerText()).doesNotContain("browser edited fact");
    }
  }

  private void signIn(Page page) {
    page.navigate(baseUrl() + "/login");
    page.locator("input[name=username]").fill(LOGIN);
    page.locator("input[name=password]").fill(PASSWORD);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.locator("input[name=currentPassword]").fill(PASSWORD);
    page.locator("input[name=replacementPassword]").fill(PASSWORD + "-changed");
    page.locator("input[name=passwordConfirmation]").fill(PASSWORD + "-changed");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change password")).click();
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + port;
  }
}
