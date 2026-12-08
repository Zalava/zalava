package org.zalava.web.surface;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.junit.UsePlaywright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.ColorScheme;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;

/**
 * Real-browser Playwright acceptance test for A2UI-MGMT-01: verifies /zalava/accounts/surface,
 * /jobs/surface, and /monitoring/surface with no LLM provider, updates an account role and verifies
 * reload persistence, and captures desktop/tablet/phone light & dark screenshots.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
class BrowserProgressiveManagementSurfacesAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_ADMIN = "browser-a2ui-mgmt-boot-" + UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_ADMIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "BrowserMgmtBoot-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void accountsJobsAndOperationsSurfacesRenderPersistAndCaptureThemes(Browser browser)
      throws Exception {
    String suffix = UUID.randomUUID().toString();
    String adminLogin = "a2ui-browser-admin-" + suffix;
    var admin = accounts.create(adminLogin, "TempPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempPass-123", "BrowserMgmtAdmin-456");

    String targetLogin = "a2ui-browser-member-" + suffix;
    var target = accounts.create(targetLogin, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(target.id(), "TempPass-123", "BrowserMgmtMember-456");

    String baseUrl = "http://127.0.0.1:" + port;
    Path shotsDir = Path.of("build", "browser-acceptance");
    Files.createDirectories(shotsDir);

    try (BrowserContext context =
        browser.newContext(
            new Browser.NewContextOptions()
                .setViewportSize(1440, 900)
                .setColorScheme(ColorScheme.LIGHT))) {
      Page page = context.newPage();
      login(page, baseUrl, adminLogin, "BrowserMgmtAdmin-456");

      // 1. /jobs/surface renders actor-scoped jobs surface
      page.navigate(baseUrl + "/jobs/surface");
      Locator jobsCard =
          page.locator("[data-trusted-surface='true'][data-surface-kind='jobs-overview']");
      PlaywrightAssertions.assertThat(jobsCard).isVisible();
      captureViewportThemes(page, shotsDir, "a2ui-mgmt-jobs");

      // 2. /monitoring/surface renders runtime operations overview
      page.navigate(baseUrl + "/monitoring/surface");
      Locator opsCard =
          page.locator("[data-trusted-surface='true'][data-surface-kind='operations-overview']");
      PlaywrightAssertions.assertThat(opsCard).isVisible();
      PlaywrightAssertions.assertThat(opsCard).containsText("Model providers & credentials");
      captureViewportThemes(page, shotsDir, "a2ui-mgmt-operations");

      // 3. /zalava/accounts/surface renders accounts, promotes member -> ADMIN, persists reload
      page.navigate(baseUrl + "/zalava/accounts/surface");
      Locator accountsCard =
          page.locator("[data-trusted-surface='true'][data-surface-kind='accounts']");
      PlaywrightAssertions.assertThat(accountsCard).isVisible();

      Locator memberRow = accountsCard.locator("[data-account-row='" + targetLogin + "']");
      PlaywrightAssertions.assertThat(memberRow).containsText("MEMBER");
      memberRow
          .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Promote"))
          .click();
      PlaywrightAssertions.assertThat(memberRow).containsText("ADMIN");

      page.reload();
      Locator reloadedRow =
          page.locator(
              "[data-trusted-surface='true'][data-surface-kind='accounts'] [data-account-row='"
                  + targetLogin
                  + "']");
      PlaywrightAssertions.assertThat(reloadedRow).containsText("ADMIN");

      captureViewportThemes(page, shotsDir, "a2ui-mgmt-accounts");
    }
  }

  private void captureViewportThemes(Page page, Path shotsDir, String prefix) {
    int[][] viewports = {{1440, 900}, {768, 1024}, {390, 844}};
    for (int[] vp : viewports) {
      page.setViewportSize(vp[0], vp[1]);
      for (String theme : new String[] {"light", "dark"}) {
        page.evaluate(
            "t => { document.documentElement.dataset.theme = t; localStorage.setItem('zalava-theme', t); }",
            theme);
        page.waitForTimeout(100);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(shotsDir.resolve(prefix + "-" + theme + "-" + vp[0] + ".png")));
      }
    }
  }

  private void login(Page page, String baseUrl, String username, String password) {
    page.navigate(baseUrl + "/login");
    page.locator("input[name='username']").fill(username);
    page.locator("input[name='password']").fill(password);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.waitForURL(url -> !url.contains("/login"));
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-browser-a2ui-mgmt-");
      Files.writeString(root.resolve("AGENT.md"), "Browser A2UI-MGMT-01 workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable browser acceptance test.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }
}
