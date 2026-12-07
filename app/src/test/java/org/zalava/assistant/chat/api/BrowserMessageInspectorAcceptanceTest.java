package org.zalava.assistant.chat.api;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;

/**
 * Real-browser acceptance tests for UI-CHAT-INSPECT-01: selected-message execution inspector,
 * default-hidden preference persistence, switching between messages with distinct evidence,
 * truthful Unavailable display for uninstrumented metrics, cross-conversation reset, keyboard
 * Escape/focus restoration, and responsive/theme screenshot capture.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import({
  ChatControllerComponentTest.ChatModelTestConfiguration.class,
  BrowserChatAccountConfiguration.class
})
class BrowserMessageInspectorAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_LOGIN = "inspector-boot-" + UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_LOGIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "InspectBootPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("spring.ai.model.chat", () -> "openai");
    registry.add("spring.ai.openai.api-key", () -> "local-scripted-model");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void inspectorSelectsSwitchesPersistsPreferenceResetsOnConversationSwitchAndCapturesThemes(
      Browser browser) throws Exception {
    String login = "inspector-user-" + UUID.randomUUID();
    var account = accounts.create(login, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(account.id(), "TempPass-123", "InspectPass-456");

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, login, "InspectPass-456");

      // 1. Inspector is hidden by default
      Locator inspector = page.locator("#chat-inspector");
      PlaywrightAssertions.assertThat(inspector).isHidden();

      // Send two messages so we have two distinct assistant runs
      page.locator("#message").fill("First message for inspector");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(page.locator(".message.assistant")).hasCount(1);

      page.locator("#message").fill("render markdown");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(page.locator(".message.assistant")).hasCount(2);

      // No inline technical <details class="answer-execution"> in main chat
      PlaywrightAssertions.assertThat(page.locator(".answer-execution")).hasCount(0);

      // 2. Click Details on first response -> opens inspector with Response 1 of 2
      Locator firstToggle = page.locator(".message.assistant .answer-details-toggle").first();
      Locator secondToggle = page.locator(".message.assistant .answer-details-toggle").nth(1);
      String firstRunId = firstToggle.getAttribute("data-run-id");
      String secondRunId = secondToggle.getAttribute("data-run-id");
      assertThat(firstRunId).isNotBlank();
      assertThat(secondRunId).isNotBlank().isNotEqualTo(firstRunId);

      firstToggle.click();
      PlaywrightAssertions.assertThat(inspector).isVisible();
      PlaywrightAssertions.assertThat(inspector.locator(".message-inspector"))
          .hasAttribute("data-inspected-run-id", firstRunId);
      assertThat(inspector.innerText())
          .contains("Response 1 of 2", "Overview", "Characters & tokens", "chars", "Unavailable")
          .contains("Context used", "Tool calls", "No recorded tool calls for this answer.");

      // Switch to Response 2 via Next response button
      inspector
          .getByRole(
              AriaRole.BUTTON,
              new Locator.GetByRoleOptions().setName("Next response").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(inspector.locator(".message-inspector"))
          .hasAttribute("data-inspected-run-id", secondRunId);
      PlaywrightAssertions.assertThat(inspector).containsText("Response 2 of 2");

      // 3. Capture steady-state desktop/tablet/phone light & dark screenshots
      Path screenshotDir = Files.createDirectories(Path.of("build/browser-acceptance"));
      page.evaluate(
          """
          () => {
            const style = document.createElement('style');
            style.id = 'zalava-test-no-transitions';
            style.textContent = '*,*::before,*::after{transition:none!important;animation:none!important;}';
            document.head.appendChild(style);
          }
          """);
      for (int[] size : new int[][] {{1440, 900}, {768, 1024}, {390, 844}}) {
        page.setViewportSize(size[0], size[1]);
        settleNavigation(page);
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.LIGHT));
        page.evaluate("() => { document.documentElement.dataset.theme = 'light'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("message-inspector-light-" + size[0] + ".png"))
                .setFullPage(true));
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK));
        page.evaluate("() => { document.documentElement.dataset.theme = 'dark'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("message-inspector-dark-" + size[0] + ".png"))
                .setFullPage(true));
      }
      page.evaluate("() => { document.documentElement.dataset.theme = 'light'; }");
      page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.LIGHT));
      page.setViewportSize(1440, 900);
      settleNavigation(page);

      // 4. Reload remembers open preference; switching conversation clears stale evidence
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      PlaywrightAssertions.assertThat(inspector).isVisible();

      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      PlaywrightAssertions.assertThat(inspector)
          .containsText("Send a message to inspect its execution details here.");
      assertThat(inspector.innerText()).doesNotContain(firstRunId, secondRunId);

      // 5. Escape closes inspector and persists closed preference
      inspector.locator("#inspector-tab-Details").focus();
      page.keyboard().press("Escape");
      PlaywrightAssertions.assertThat(inspector).isHidden();
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      PlaywrightAssertions.assertThat(inspector).isHidden();
    }
  }

  private void signIn(Page page, String login, String password) {
    page.navigate("http://127.0.0.1:" + port + "/login");
    page.locator("input[name=username]").fill(login);
    page.locator("input[name=password]").fill(password);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.waitForURL("**/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
  }

  private static void settleNavigation(Page page) {
    page.waitForFunction(
        """
        () => {
          const menu = document.querySelector('.navbar-menu');
          if (!menu || window.innerWidth > 1024) return true;
          const bounds = menu.getBoundingClientRect();
          return menu.classList.contains('is-active') ? Math.abs(bounds.left) < .5 : bounds.right <= .5;
        }
        """);
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-message-inspector-browser-");
      Files.writeString(root.resolve("AGENT.md"), "Message inspector acceptance test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }
}
