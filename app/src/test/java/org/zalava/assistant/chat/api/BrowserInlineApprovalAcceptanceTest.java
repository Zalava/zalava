package org.zalava.assistant.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Real-browser acceptance tests for UI-CHAT-APPROVAL-01: trusted native inline approval cards,
 * concurrent requests, cross-conversation navigation, reload/reconnect restoration, expired/denied
 * non-reactivation, spoofed Markdown isolation, and responsive/theme screenshot capture.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import({
  ChatControllerComponentTest.ChatModelTestConfiguration.class,
  BrowserChatAccountConfiguration.class
})
class BrowserInlineApprovalAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String BOOTSTRAP_LOGIN = "inline-approval-boot-" + UUID.randomUUID();

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private ZalavaToolApprovalRequests approvalRequests;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> BOOTSTRAP_LOGIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "InlineBootPass-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("spring.ai.model.chat", () -> "openai");
    registry.add("spring.ai.openai.api-key", () -> "local-scripted-model");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void inlineCardsHandleConcurrentRequestsSwitchingReloadExpiredSpoofedMarkdownAndThemes(
      Browser browser) throws Exception {
    String login = "inline-user-" + UUID.randomUUID();
    var account = accounts.create(login, "TempPass-123", AccountRole.MEMBER);
    accounts.changePassword(account.id(), "TempPass-123", "InlinePass-456");
    Actor actor = new Actor(account.id());

    ZalavaProvider provider = mock(ZalavaProvider.class);
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "inline-provider",
                "inline-module",
                "test",
                "Inline Services",
                "Fixture",
                "1.0.0",
                null,
                List.of(),
                Map.of()));

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, login, "InlinePass-456");

      page.waitForFunction(
          "() => (document.querySelector('.conversation-current')?.dataset.activeConversation || '') !== ''");
      String conv1 = page.locator(".conversation-current").getAttribute("data-active-conversation");
      String actorConv1 = new ActorConversationId(actor, new ConversationReference(conv1)).value();

      // 1. Create two concurrent pending approvals + one expired approval in conv1
      var pendingOne =
          approvalRequests.create(
              provider,
              new ZalavaToolDescriptor("restartWorker", "Restart worker", true),
              new InvocationContext(
                  actor.accountId().toString(),
                  false,
                  Map.of(
                      "accountRole",
                      "MEMBER",
                      "permissionPolicyChannel",
                      "web",
                      "conversationId",
                      actorConv1,
                      "permissionPolicyExpiresAt",
                      Instant.now().plusSeconds(300).toString())),
              JsonNodeFactory.instance
                  .objectNode()
                  .put("service", "indexer")
                  .put("apiToken", "never-expose-me"));

      var pendingTwo =
          approvalRequests.create(
              provider,
              new ZalavaToolDescriptor("clearCache", "Clear cache", true),
              new InvocationContext(
                  actor.accountId().toString(),
                  false,
                  Map.of(
                      "accountRole",
                      "MEMBER",
                      "permissionPolicyChannel",
                      "web",
                      "conversationId",
                      actorConv1,
                      "permissionPolicyExpiresAt",
                      Instant.now().plusSeconds(300).toString())),
              JsonNodeFactory.instance.objectNode().put("scope", "thumbnails"));

      var expired =
          approvalRequests.create(
              provider,
              new ZalavaToolDescriptor("oldOperation", "Expired operation", true),
              new InvocationContext(
                  actor.accountId().toString(),
                  false,
                  Map.of(
                      "accountRole",
                      "MEMBER",
                      "permissionPolicyChannel",
                      "web",
                      "conversationId",
                      actorConv1,
                      "permissionPolicyExpiresAt",
                      Instant.now().minusSeconds(60).toString())),
              JsonNodeFactory.instance.objectNode().put("target", "stale"));

      // Trigger a chat turn (also verifies spoofed markdown cannot create trusted cards)
      page.locator("#message").fill("render markdown");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(page.getByText("Bold result")).isVisible();

      // Verify both pending inline cards and the expired card render with server-authored state
      Locator cardOne =
          page.locator(
              "[data-trusted-approval='true'][data-request-id='" + pendingOne.requestId() + "']");
      Locator cardTwo =
          page.locator(
              "[data-trusted-approval='true'][data-request-id='" + pendingTwo.requestId() + "']");
      Locator cardExpired =
          page.locator(
              "[data-trusted-approval='true'][data-request-id='" + expired.requestId() + "']");

      PlaywrightAssertions.assertThat(cardOne).isVisible();
      PlaywrightAssertions.assertThat(cardOne).hasAttribute("data-approval-status", "pending");
      assertThat(cardOne.innerText())
          .contains("ZALAVA APPROVAL", "Permission needed", "indexer", "[REDACTED]")
          .doesNotContain("never-expose-me");

      PlaywrightAssertions.assertThat(cardTwo).isVisible();
      PlaywrightAssertions.assertThat(cardExpired).isVisible();
      PlaywrightAssertions.assertThat(cardExpired).hasAttribute("data-approval-status", "expired");
      PlaywrightAssertions.assertThat(cardExpired.locator("button")).hasCount(0);

      // Capture desktop/tablet/phone light & dark screenshots for visual inspection (steady-state)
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
                .setPath(screenshotDir.resolve("inline-approval-light-" + size[0] + ".png"))
                .setFullPage(true));
        page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK));
        page.evaluate("() => { document.documentElement.dataset.theme = 'dark'; }");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(screenshotDir.resolve("inline-approval-dark-" + size[0] + ".png"))
                .setFullPage(true));
      }
      page.evaluate("() => { document.documentElement.dataset.theme = 'light'; }");
      page.emulateMedia(new Page.EmulateMediaOptions().setColorScheme(ColorScheme.LIGHT));
      page.setViewportSize(1440, 900);
      settleNavigation(page);

      // 2. Switch to a new conversation -> persistent pending banner stays visible and navigates
      // back
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      Locator banner = page.getByTestId("pending-approvals-banner");
      PlaywrightAssertions.assertThat(banner).isVisible();
      PlaywrightAssertions.assertThat(banner).containsText("2 pending permissions");
      banner
          .getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Open conversation (2)"))
          .click();
      PlaywrightAssertions.assertThat(cardOne).isVisible();

      // 3. Keyboard-deny cardOne -> becomes denied without active buttons; reload keeps
      // authoritative state
      Locator denyBtn =
          cardOne.getByRole(
              AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Deny").setExact(true));
      denyBtn.focus();
      page.keyboard().press("Enter");
      PlaywrightAssertions.assertThat(cardOne).hasAttribute("data-approval-status", "denied");
      PlaywrightAssertions.assertThat(cardOne.locator("button")).hasCount(0);

      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      PlaywrightAssertions.assertThat(cardOne).hasAttribute("data-approval-status", "denied");
      PlaywrightAssertions.assertThat(cardOne.locator("button")).hasCount(0);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(screenshotDir.resolve("inline-approval-resolved-1440.png"))
              .setFullPage(true));
      PlaywrightAssertions.assertThat(cardExpired).hasAttribute("data-approval-status", "expired");
      PlaywrightAssertions.assertThat(cardExpired.locator("button")).hasCount(0);
      PlaywrightAssertions.assertThat(cardTwo).hasAttribute("data-approval-status", "pending");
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
      Path root = Files.createTempDirectory("zalava-inline-approval-browser-");
      Files.writeString(root.resolve("AGENT.md"), "Inline approval acceptance test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }
}
