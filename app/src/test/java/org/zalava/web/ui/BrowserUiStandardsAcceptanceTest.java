package org.zalava.web.ui;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.deque.html.axecore.playwright.AxeBuilder;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.knowledge.memory.application.port.in.MemoryPromotions;
import org.zalava.knowledge.memory.domain.MemoryProposal;
import org.zalava.knowledge.memory.domain.MemoryProposalDraft;
import org.zalava.knowledge.memory.domain.MemoryScope;
import org.zalava.support.BrowserZalavaAcceptanceTest;
import org.zalava.support.DelegatingTestChatModel;
import org.zalava.support.ZalavaComponentTestInitializer;
import reactor.core.publisher.Flux;

/** Real host/browser regressions for shared UI states and actor-owned library actions. */
@BrowserZalavaAcceptanceTest
class BrowserUiStandardsAcceptanceTest {
  private static final String PASSWORD = "UiStandardsTestPassword-123";
  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private MemoryPromotions promotions;
  @Autowired private DelegatingTestChatModel testChatModel;
  private Actor actor;
  private BrowserContext context;
  private Page page;

  @BeforeEach
  void signIn(Browser browser) throws IOException {
    testChatModel.use(scriptedModel());
    Files.writeString(
        ZalavaComponentTestInitializer.logFilePath(),
        "INFO Synthetic processing fixture ready.\nWARN Synthetic failed operation, safe to retry.\n",
        StandardOpenOption.CREATE,
        StandardOpenOption.APPEND);
    String login = "ui-standards-" + UUID.randomUUID();
    var account = accounts.create(login, PASSWORD, AccountRole.ADMIN);
    accounts.changePassword(account.id(), PASSWORD, PASSWORD + "-changed");
    actor = new Actor(account.id());
    context = browser.newContext();
    page = context.newPage();
    page.navigate(base() + "/login");
    page.locator("#username").fill(login);
    page.locator("#password").fill(PASSWORD + "-changed");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
  }

  @AfterEach
  void close() {
    if (context != null) context.close();
  }

  @Test
  void secondaryHoverHasReadableContrastAndSharedTokens() {
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/chat");
    page.locator(".inspector-toggle").click();
    var contextTab = page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Context"));
    contextTab.hover();
    page.waitForFunction(
        """
        () => document.getAnimations().every(animation => animation.playState !== 'running')
        """);
    double contrast =
        ((Number)
                contextTab.evaluate(
                    """
        el => {
          const luminance = color => {
            const rgb = color.match(/[\\d.]+/g).slice(0, 3).map(Number).map(v => v / 255)
              .map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
            return rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722;
          };
          const style = getComputedStyle(el);
          const a = luminance(style.color), b = luminance(style.backgroundColor);
          return (Math.max(a,b) + .05) / (Math.min(a,b) + .05);
        }
        """))
            .doubleValue();
    assertThat(contrast).isGreaterThanOrEqualTo(4.5);
    page.navigate(base() + "/knowledge");
    assertThat(
            page.evaluate(
                "getComputedStyle(document.documentElement).getPropertyValue('--zalava-color-primary').trim()"))
        .isEqualTo("#0f766e");
  }

  @Test
  void themeSwitcherPersistsDarkAndLightModesWithReadableContrast() throws Exception {
    Path captureDir = Files.createDirectories(Path.of("build/browser-acceptance/ui-refresh"));
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/dashboard");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("dashboard-light-1440.png")));
    page.navigate(base() + "/chat");
    page.locator("#message").waitFor();
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("chat-light-1440.png")));
    page.navigate(base() + "/modules");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("modules-light-1440.png")));
    page.navigate(base() + "/settings?section=permissions");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("settings-light-1440.png")));
    page.locator("[data-theme-choice='dark']").click();
    assertThat(page.locator("html")).hasAttribute("data-theme", "dark");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("settings-dark-1440.png")));
    page.navigate(base() + "/dashboard");
    assertThat(page.locator("html")).hasAttribute("data-theme", "dark");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("dashboard-dark-1440.png")));
    double darkContrast =
        ((Number)
                page.locator(".dashboard-metric .title")
                    .first()
                    .evaluate(
                        """
        el => {
          const luminance = color => {
            const rgb = color.match(/[\\d.]+/g).slice(0, 3).map(Number).map(v => v / 255)
              .map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
            return rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722;
          };
          const fg = getComputedStyle(el).color;
          const bg = getComputedStyle(el.closest('.box')).backgroundColor;
          const a = luminance(fg), b = luminance(bg);
          return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
        }
        """))
            .doubleValue();
    assertThat(darkContrast).isGreaterThanOrEqualTo(4.5);
    page.locator("[data-nav-collapse]").click();
    page.waitForFunction(
        "Math.round(document.querySelector('.zalava-navbar').getBoundingClientRect().width) === 56");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("dashboard-dark-rail-1440.png")));
    page.locator("[data-nav-collapse]").click();
    page.navigate(base() + "/chat");
    page.locator("#message").waitFor();
    page.screenshot(new Page.ScreenshotOptions().setPath(captureDir.resolve("chat-dark-1440.png")));
    page.setViewportSize(768, 1024);
    page.navigate(base() + "/dashboard");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("dashboard-dark-768.png")));
    page.setViewportSize(390, 844);
    page.navigate(base() + "/dashboard");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("dashboard-dark-390.png")));
    page.locator(".navbar-burger").click();
    page.locator(".zalava-navigation-close").waitFor();
    page.locator("[data-theme-toggle]").click();
    assertThat(page.locator("html")).hasAttribute("data-theme", "light");
    page.screenshot(
        new Page.ScreenshotOptions().setPath(captureDir.resolve("drawer-light-390.png")));
  }

  @Test
  void multilineEditingUsesAnExplicitHistoryShortcutAndReconnectRetainsDraft() {
    page.addInitScript(
        """
        window.reviewSockets = [];
        const NativeSocket = window.WebSocket;
        window.WebSocket = class extends NativeSocket {
          constructor(...args) { super(...args); window.reviewSockets.push(this); }
        };
        """);
    page.navigate(base() + "/chat");
    var message = page.locator("#message");
    message.fill("History seed");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
        .click();
    assertThat(page.locator(".message.assistant")).containsText("Scripted UI reply");
    message.fill("First line\nSecond line");
    message.press("ArrowUp");
    assertThat(message).hasValue("First line\nSecond line");
    message.press("Alt+ArrowUp");
    assertThat(message).hasValue("History seed");
    message.press("Alt+ArrowDown");
    assertThat(message).hasValue("First line\nSecond line");
    page.evaluate("window.reviewSockets.forEach(socket => socket.close())");
    assertThat(page.locator(".zalava-status")).containsText("Disconnected");
    assertThat(page.locator(".zalava-status")).hasAttribute("data-state", "error");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Reconnect").setExact(true))
        .click();
    assertThat(page.locator(".zalava-status")).containsText("Connected");
    assertThat(message).hasValue("First line\nSecond line");
  }

  @Test
  void memorySubmitDisablesTheImplicitSubmitterAndDeletionRequiresASecondAction() {
    page.navigate(base() + "/memory");
    page.locator("#proposal-text").fill("Disposable standards preference");
    page.evaluate(
        """
        document.addEventListener('submit', function (event) {
          sessionStorage.setItem('review-submit-disabled', String(event.target.querySelector('[data-action=save-memory]').disabled));
        });
        """);
    page.locator("[data-action=save-memory]").click();
    assertThat(page.getByText("Memory saved.")).isVisible();
    assertThat(page.evaluate("sessionStorage.getItem('review-submit-disabled')")).isEqualTo("true");
    assertThat(page.locator("[data-memory-proposal]")).hasCount(0);
    var entry = page.locator("[data-memory-entry]").first();
    entry.locator("[data-action=delete]").click();
    assertThat(entry).containsText("Disposable standards preference");
    entry
        .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Cancel").setExact(true))
        .click();
    assertThat(entry.locator(".destructive-confirmation")).not().hasAttribute("open", "");
    entry.locator("[data-action=delete]").click();
    entry.locator("[data-action=confirm-delete]").click();
    assertThat(page.getByText("Memory deleted.")).isVisible();
    assertThat(page.locator("[data-memory-entry]")).hasCount(0);
  }

  @Test
  void knowledgeHasSourceActionsConfirmationAndUsefulNoResults() {
    page.navigate(base() + "/knowledge?query=does-not-exist");
    assertThat(page.getByText("No matching sources.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    page.getByRole(
            AriaRole.LINK, new Page.GetByRoleOptions().setName("Clear filters").setExact(true))
        .click();
    page.locator("#knowledge-file")
        .setInputFiles(
            new FilePayload(
                "standards-review.txt",
                "text/plain",
                "Review fixture".getBytes(StandardCharsets.UTF_8)));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Upload").setExact(true))
        .click();
    page.getByRole(
            AriaRole.LINK,
            new Page.GetByRoleOptions().setName("standards-review.txt").setExact(true))
        .click();
    assertThat(page.locator("h1")).hasText("standards-review.txt");
    assertThat(page.locator("[data-source-actions]")).isVisible();
    assertThat(page.locator("[data-action=delete]").boundingBox().height)
        .isEqualTo(page.locator("[data-source-actions] button").first().boundingBox().height);
    page.locator("[data-action=delete]").click();
    assertThat(page.locator("[data-action=confirm-delete]")).isVisible();
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Cancel").setExact(true))
        .click();
    page.reload();
    assertThat(page.locator("h1")).hasText("standards-review.txt");
    page.locator("[data-action=delete]").click();
    page.locator("[data-action=confirm-delete]").click();
    assertThat(page.getByText("Source deleted.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
  }

  @Test
  void externalSubmitterAndJobCardsUseSharedFeedbackAndSpacing() {
    page.navigate(base() + "/settings");
    page.evaluate(
        """
        document.addEventListener('submit', function () {
          sessionStorage.setItem('review-external-disabled', String(document.querySelector('[form="instructions-form"]').disabled));
        });
        """);
    page.getByRole(
            AriaRole.BUTTON,
            new Page.GetByRoleOptions().setName("Save instructions").setExact(true))
        .click();
    assertThat(page.getByText("Workspace instructions updated.")).isVisible();
    assertThat(page.evaluate("sessionStorage.getItem('review-external-disabled')"))
        .isEqualTo("true");
    page.navigate(base() + "/jobs");
    assertThat(
            ((Number)
                    page.locator(".job-evidence section")
                        .first()
                        .evaluate("el => parseFloat(getComputedStyle(el).paddingLeft)"))
                .doubleValue())
        .isGreaterThanOrEqualTo(16);
  }

  @Test
  void conversationCommandsShowPendingAndConfirmedOutcomes() {
    page.addInitScript(
        """
        const NativeSocket = window.WebSocket;
        window.WebSocket = class extends NativeSocket {
          send(data) {
            const type = JSON.parse(data).type;
            if (type === 'chat.create' || type === 'chat.rename') {
              setTimeout(() => super.send(data), 1000);
            } else super.send(data);
          }
        };
        """);
    page.navigate(base() + "/chat");
    var create =
        page.getByRole(
            AriaRole.BUTTON,
            new Page.GetByRoleOptions().setName("New conversation").setExact(true));
    assertThat(create).isEnabled();
    create.click();
    assertThat(page.getByText("Creating conversation…", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(create).isDisabled();
    assertThat(page.getByText("Conversation created.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    page.locator(".conversation-options summary").click();
    page.locator("#conversation-name").fill("UI confirmation test");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save name").setExact(true))
        .click();
    assertThat(
            page.getByText("Saving conversation name…", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(page.locator("#conversation-name")).isDisabled();
    assertThat(
            page.getByText("Conversation name saved.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(page.locator(".conversation-current-title")).containsText("UI confirmation test");
    assertThat(page.locator(".conversation-item.is-active")).containsText("UI confirmation test");
  }

  @Test
  void anUnacknowledgedConversationChangeOffersRecoveryWithoutLosingTheDraft() throws Exception {
    page.addInitScript(
        """
        const NativeSocket = window.WebSocket;
        window.WebSocket = class extends NativeSocket {
          send(data) { if (JSON.parse(data).type !== 'chat.create') super.send(data); }
        };
        """);
    page.navigate(base() + "/chat");
    var create =
        page.getByRole(
            AriaRole.BUTTON,
            new Page.GetByRoleOptions().setName("New conversation").setExact(true));
    assertThat(create).isEnabled();
    page.locator("#message").fill("Keep this unsent draft");
    create.click();
    var reconnect =
        page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Reconnect").setExact(true));
    reconnect.waitFor(new Locator.WaitForOptions().setTimeout(20000));
    Path diagnostics = Files.createDirectories(Path.of("build/browser-acceptance/ui-standards"));
    for (int width : List.of(1440, 768, 390)) {
      page.setViewportSize(width, 900);
      if (width <= 1024)
        page.waitForFunction(
            """
          () => { const menu = document.querySelector('.navbar-menu');
            return getComputedStyle(menu).visibility === 'hidden' && menu.getBoundingClientRect().right <= 1; }
          """);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("conversation-recovery-" + width + ".png"))
              .setFullPage(true));
    }
    reconnect.click();
    assertThat(create).isEnabled();
    assertThat(page.locator("#message")).hasValue("Keep this unsent draft");
  }

  @Test
  void compactScreensRemainContainedAndUsableAtAllThreeViewports() throws Exception {
    Path diagnostics =
        Files.createDirectories(Path.of("build/browser-acceptance/compact-findings"));
    page.navigate(base() + "/knowledge");
    var upload =
        page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Upload").setExact(true));
    assertThat(upload).isDisabled();
    page.locator("#knowledge-file")
        .setInputFiles(
            new FilePayload(
                "compact-layout.txt",
                "text/plain",
                "Disposable compact layout fixture".getBytes(StandardCharsets.UTF_8)));
    assertThat(upload).isEnabled();
    upload.click();
    assertThat(
            page.getByText(
                "Source uploaded for processing.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    page.navigate(base() + "/memory");
    page.locator("#proposal-text").fill("Compact browser fixture memory");
    page.locator("[data-action=save-memory]").click();
    assertThat(page.getByText("Memory saved.")).isVisible();
    assertThat(page.locator("[data-memory-proposal]")).hasCount(0);
    String memoryUrl = page.locator("[data-memory-entry] a").first().getAttribute("href");
    for (int width : List.of(1440, 768, 390)) {
      page.setViewportSize(width, 900);
      for (String route :
          List.of(
              "/chat",
              "/knowledge",
              "/memory",
              memoryUrl,
              "/account/password",
              "/zalava/accounts",
              "/settings?section=provider",
              "/monitoring",
              "/monitoring/logs")) {
        page.navigate(base() + route);
        assertThat(page.locator("main h1:visible, main h2:visible").first()).isVisible();
        page.waitForFunction("document.fonts.status === 'loaded'");
        if (route.equals("/chat")) assertThat(page.locator("#message")).isEnabled();
        if (route.equals("/monitoring/logs")) {
          assertThat(page.locator(".zalava-log-output"))
              .containsText("Synthetic processing fixture");
          assertThat(
                  page.locator(".zalava-log-output")
                      .textContent()
                      .lines()
                      .filter(String::isBlank)
                      .count())
              .isZero();
        }
        if (width <= 1024)
          page.waitForFunction(
              """
            () => { const menu = document.querySelector('.navbar-menu');
              return !menu || (getComputedStyle(menu).visibility === 'hidden' && menu.getBoundingClientRect().right <= 1); }
            """);
        assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
            .isEqualTo(true);
        String name = route.replaceAll("[^a-zA-Z0-9]+", "-");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(diagnostics.resolve(name + "-" + width + ".png"))
                .setFullPage(true));
      }
    }
    page.navigate(base() + memoryUrl);
    var save = page.locator("[data-action=save]");
    save.focus();
    assertThat(save).isFocused();
    page.locator("#memory-text").fill("Edited through compact action row");
    save.click();
    assertThat(page.locator("[data-memory-text]")).hasText("Edited through compact action row");
  }

  @Test
  void narrowWorkspaceDetailsRevealThePanelAndReturnFocusOnClose() {
    page.setViewportSize(390, 900);
    page.navigate(base() + "/chat");
    assertThat(page.locator("#message")).isEnabled();
    var toggle = page.locator(".inspector-toggle");
    toggle.click();
    assertThat(toggle).hasAttribute("aria-expanded", "true");
    assertThat(page.locator("#chat-inspector")).isInViewport();
    assertThat(page.locator(".chat-primary")).isHidden();
    page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details").setExact(true))
        .click();
    assertThat(toggle).isFocused();
    assertThat(page.locator("#message")).isVisible();
  }

  @Test
  void newQuestionsAndRepliesStayVisibleInLongConversations() {
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/chat");
    var message = page.locator("#message");
    for (int index = 0; index < 8; index++) {
      message.fill("Question " + index + "\n" + "A long line of test context. ".repeat(60));
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      assertThat(page.locator(".messages")).hasAttribute("aria-busy", "false");
      assertThat(page.locator(".message.assistant")).hasCount(index + 1);
      assertThat(page.locator(".message.assistant").last()).isInViewport();
      page.waitForFunction(
          """
          () => { const panel = document.querySelector('.messages');
            return panel.scrollHeight - panel.scrollTop - panel.clientHeight < 5; }
          """);
    }
    var detailsToggle = page.locator(".message.assistant .answer-details-toggle").last();
    assertThat(detailsToggle).isVisible();
    detailsToggle.click();
    assertThat(page.locator("#chat-inspector")).containsText("Context used");
    page.reload();
    assertThat(page.locator(".message.assistant .answer-details-toggle")).hasCount(8);
  }

  @Test
  void memorySuggestionsCanBeApprovedAndRejectedBesideChat() throws Exception {
    var approved =
        promotions.propose(
            actor,
            MemoryProposalDraft.of(
                MemoryScope.USER,
                "A pending browser preference " + "Full detail. ".repeat(25) + "Proposal ending"));
    var rejected =
        promotions.propose(
            actor, MemoryProposalDraft.of(MemoryScope.USER, "A second browser preference"));
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/chat");
    page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Review 2 memory proposals"))
        .click();
    var first =
        page.locator(".memory-review-entry")
            .filter(
                new Locator.FilterOptions()
                    .setHasText(
                        "A pending browser preference "
                            + "Full detail. ".repeat(25)
                            + "Proposal ending"));
    assertThat(first).containsText("Proposal ending");
    Path pendingDiagnostics =
        Files.createDirectories(Path.of("build/browser-acceptance/compact-findings"));
    for (int width : List.of(1440, 768, 390)) {
      page.setViewportSize(width, 900);
      assertThat(page.locator("#chat-inspector")).isVisible();
      if (width <= 1024)
        page.waitForFunction(
            """
          () => { const menu = document.querySelector('.navbar-menu');
            return getComputedStyle(menu).visibility === 'hidden' && menu.getBoundingClientRect().right <= 1; }
          """);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(pendingDiagnostics.resolve("chat-memory-pending-" + width + ".png"))
              .setFullPage(true));
    }
    first
        .getByRole(
            AriaRole.BUTTON,
            new Locator.GetByRoleOptions().setName("Approve memory").setExact(true))
        .click();
    assertThat(
            page.getByText(
                "Memory approved and stored.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(promotions.get(actor, approved.id()).status())
        .isEqualTo(MemoryProposal.Status.APPROVED);
    var second =
        page.locator(".memory-review-entry")
            .filter(new Locator.FilterOptions().setHasText("A second browser preference"));
    second
        .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Reject").setExact(true))
        .click();
    assertThat(page.getByText("Proposal rejected.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(promotions.get(actor, rejected.id()).status())
        .isEqualTo(MemoryProposal.Status.REJECTED);
    Path diagnostics =
        Files.createDirectories(Path.of("build/browser-acceptance/compact-findings"));
    page.screenshot(
        new Page.ScreenshotOptions().setPath(diagnostics.resolve("chat-memory-decisions-390.png")));
    page.reload();
    page.locator(".inspector-toggle").click();
    page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Context").setExact(true))
        .click();
    assertThat(page.locator(".memory-review-entry")).hasCount(0);
    assertThat(page.locator("#message")).isEnabled();
    String memoryId = promotions.get(actor, approved.id()).memoryId();
    page.navigate(base() + "/memory/" + memoryId);
    page.locator("[data-action=confirm-action]").click();
    assertThat(page.locator("[data-memory-text]")).containsText("Proposal ending");
    page.locator("[data-cancel-confirmation]").first().click();
    assertThat(page.locator("[data-action=confirm-action-submit]")).isHidden();
    page.locator("[data-action=confirm-action]").click();
    page.locator("[data-action=confirm-action-submit]").click();
    assertThat(page.getByText("Proposal revoked.", new Page.GetByTextOptions().setExact(true)))
        .isVisible();
    assertThat(promotions.get(actor, approved.id()).status())
        .isEqualTo(MemoryProposal.Status.REVOKED);
  }

  @Test
  void authenticatedErrorsShowTheCurrentIdentityAndRecoveryNavigation() throws Exception {
    String login = accounts.findById(actor.accountId()).orElseThrow().loginName();
    Path diagnostics =
        Files.createDirectories(Path.of("build/browser-acceptance/compact-findings"));
    for (int width : List.of(1440, 768, 390)) {
      page.setViewportSize(width, 900);
      var response = page.navigate(base() + "/missing-compact-fixture");
      assertThat(response.status()).isEqualTo(404);
      assertThat(page.locator(".zalava-account-identity")).containsText(login);
      assertThat(
              page.getByRole(
                  AriaRole.LINK,
                  new Page.GetByRoleOptions().setName("Return to Chat").setExact(true)))
          .isVisible();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(diagnostics.resolve("authenticated-error-" + width + ".png"))
              .setFullPage(true));
    }
  }

  @Test
  void highTrafficScreensUseCompactWarmCalmLayoutsWithoutOverflow() throws Exception {
    var member =
        accounts.create("cutover-member-" + UUID.randomUUID(), PASSWORD, AccountRole.MEMBER);
    Path captureDir = Files.createDirectories(Path.of("build/browser-acceptance/ui-refresh-03"));
    // Desktop (1440x900) Light
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/dashboard");
    assertThat(page.locator(".dashboard-metrics .dashboard-metric")).hasCount(3);
    var workCards = page.locator(".dashboard-work-grid > .dashboard-activity");
    assertThat(workCards).hasCount(2);
    var leftWork = workCards.nth(0).boundingBox();
    var rightWork = workCards.nth(1).boundingBox();
    assertThat(rightWork.y).isEqualTo(leftWork.y);
    assertThat(rightWork.x).isGreaterThan(leftWork.x + leftWork.width);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("dashboard-light-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/modules");
    assertThat(page.locator("main").boundingBox().x)
        .isGreaterThanOrEqualTo(page.locator(".zalava-navbar").boundingBox().width);
    page.locator("[data-module-developer-options] summary").click();
    var uploadPanel = page.locator(".module-dev-panel").nth(0).boundingBox();
    var jarInput = page.locator("#module-jar").boundingBox();
    var uploadBtn = page.locator("[data-action=upload-module]").boundingBox();
    assertThat(jarInput.x + jarInput.width).isLessThan(uploadBtn.x);
    assertThat(uploadBtn.x + uploadBtn.width)
        .isLessThanOrEqualTo(uploadPanel.x + uploadPanel.width);
    var localPanel = page.locator(".module-dev-panel").nth(1).boundingBox();
    var dirInput = page.locator("#local-project-directory").boundingBox();
    var modIdInput = page.locator("#local-module-id").boundingBox();
    var versionInput = page.locator("#local-module-version").boundingBox();
    var reqInput = page.locator("#local-development-request").boundingBox();
    var prepareBtn = page.locator("[data-action=prepare-local-module]").boundingBox();
    assertThat(dirInput.x + dirInput.width).isLessThanOrEqualTo(localPanel.x + localPanel.width);
    assertThat(modIdInput.x + modIdInput.width).isLessThan(versionInput.x);
    assertThat(versionInput.x + versionInput.width).isLessThan(reqInput.x);
    assertThat(reqInput.x + reqInput.width).isLessThan(prepareBtn.x);
    assertThat(prepareBtn.width).isGreaterThanOrEqualTo(72);
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("modules-light-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/jobs");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("jobs-light-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/settings?section=provider");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("settings-provider-light-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/zalava/accounts/permissions");
    assertThat(page.locator("main").boundingBox().x)
        .isGreaterThanOrEqualTo(page.locator(".zalava-navbar").boundingBox().width);
    page.locator("#permission-subject").waitFor();
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("permissions-light-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/zalava/accounts");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("accounts-light-1440.png"))
            .setFullPage(true));

    // Switch to Dark mode and verify Desktop, Tablet (768x1024), and Phone (390x844)
    page.navigate(base() + "/settings?section=permissions");
    page.locator("[data-theme-choice='dark']").click();
    assertThat(page.locator("html")).hasAttribute("data-theme", "dark");

    page.navigate(base() + "/dashboard");
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("dashboard-dark-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/zalava/accounts/permissions");
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("permissions-dark-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/modules");
    page.locator("[data-module-developer-options] summary").click();
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("modules-dark-1440.png"))
            .setFullPage(true));

    page.navigate(base() + "/zalava/accounts");
    var accountRow =
        page.locator("[data-account-id]")
            .filter(
                new Locator.FilterOptions()
                    .setHas(
                        page.getByRole(
                            AriaRole.BUTTON,
                            new Page.GetByRoleOptions().setName("Reset password for"))))
            .first();
    accountRow
        .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Reset password for"))
        .click();
    var firstAccountCard = accountRow.boundingBox();
    var resetInput = accountRow.locator("form input[type=password]").first().boundingBox();
    assertThat(resetInput.x + resetInput.width)
        .isLessThanOrEqualTo(firstAccountCard.x + firstAccountCard.width);
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("accounts-dark-1440.png"))
            .setFullPage(true));

    // Tablet (768x1024)
    page.setViewportSize(768, 1024);
    page.navigate(base() + "/dashboard");
    var tabletMetrics = page.locator(".dashboard-metrics .dashboard-metric");
    assertThat(tabletMetrics.nth(1).boundingBox().y)
        .isEqualTo(tabletMetrics.nth(0).boundingBox().y);
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("dashboard-dark-768.png"))
            .setFullPage(true));

    // Phone (390x844)
    page.setViewportSize(390, 844);
    for (String route :
        List.of(
            "/dashboard",
            "/modules",
            "/jobs",
            "/zalava/accounts",
            "/zalava/accounts/permissions")) {
      page.navigate(base() + route);
      assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
          .as("No horizontal overflow on %s at 390px", route)
          .isEqualTo(true);
    }
    page.navigate(base() + "/dashboard");
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("dashboard-dark-390.png"))
            .setFullPage(true));
    page.navigate(base() + "/modules");
    page.locator("[data-module-developer-options] summary").click();
    var narrowLocalPanel = page.locator(".module-dev-panel").nth(1).boundingBox();
    var narrowDirInput = page.locator("#local-project-directory").boundingBox();
    assertThat(narrowDirInput.x + narrowDirInput.width)
        .isLessThanOrEqualTo(narrowLocalPanel.x + narrowLocalPanel.width);
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("modules-dark-390.png"))
            .setFullPage(true));
    page.navigate(base() + "/zalava/accounts/permissions");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .isEqualTo(true);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("permissions-dark-390.png"))
            .setFullPage(true));

    Path cutoverCaptures =
        Files.createDirectories(Path.of("build/browser-acceptance/a2ui-cutover"));
    for (String theme : List.of("light", "dark")) {
      for (int[] viewport : new int[][] {{1440, 900}, {768, 1024}, {390, 844}}) {
        page.setViewportSize(viewport[0], viewport[1]);
        for (String kind : List.of("module-list", "accounts", "role-permissions")) {
          String route =
              switch (kind) {
                case "module-list" -> "/modules";
                case "accounts" -> "/zalava/accounts";
                default -> "/zalava/accounts/permissions?subject=" + member.id();
              };
          page.navigate(base() + route);
          page.locator("html").evaluate("(root, theme) => root.dataset.theme = theme", theme);
          var surface = page.locator("[data-trusted-surface][data-surface-kind='" + kind + "']");
          surface.waitFor();
          page.waitForFunction(
              "() => innerWidth > 1024 || (() => { const menu = document.querySelector('#zalava-product-navigation'); return !menu || (getComputedStyle(menu).visibility === 'hidden' && menu.getBoundingClientRect().right <= 1); })()");
          assertThat(
                  (Boolean)
                      surface.evaluate(
                          """
              element => [element, ...element.querySelectorAll('select, input, button, a')].every(control => {
                const bounds = control.getBoundingClientRect();
                return bounds.left >= -1 && bounds.right <= innerWidth + 1;
              }) && document.documentElement.scrollWidth <= innerWidth
              """))
              .as("%s remains contained at %spx in %s mode", route, viewport[0], theme)
              .isTrue();
          if (kind.equals("accounts")) {
            page.locator("[data-account-id='" + member.id() + "']")
                .getByRole(
                    AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Reset password for"))
                .click();
          }
          page.waitForFunction(
              "() => document.getAnimations().every(animation => animation.playState !== 'running')");
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setFullPage(true)
                  .setPath(
                      cutoverCaptures.resolve(kind + "-" + theme + "-" + viewport[0] + ".png")));
        }
      }
    }

    // Login screen in Dark and Light (1440 and 390)
    page.navigate(base() + "/login");
    assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("login-dark-390.png"))
            .setFullPage(true));
    page.setViewportSize(1440, 900);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("login-dark-1440.png"))
            .setFullPage(true));
  }

  @Test
  void uiQualityAuditVerifiesDarkDangerContrastButtonVariantsAndSelectAlignment() throws Exception {
    Path captureDir =
        Files.createDirectories(Path.of("build/browser-acceptance/ui-acceptance-fixes-01"));
    String contrastFn =
        """
        el => {
          const parseRgba = value => {
            const nums = value.match(/[\\d.]+/g);
            if (!nums) return [0, 0, 0, 0];
            return [Number(nums[0]), Number(nums[1]), Number(nums[2]), nums.length > 3 ? Number(nums[3]) : 1];
          };
          const blend = (fg, bg) => {
            const a = fg[3];
            return [
              fg[0] * a + bg[0] * (1 - a),
              fg[1] * a + bg[1] * (1 - a),
              fg[2] * a + bg[2] * (1 - a),
              1
            ];
          };
          const effectiveBg = node => {
            let cur = node;
            const layers = [];
            while (cur && cur.nodeType === 1) {
              const bg = parseRgba(getComputedStyle(cur).backgroundColor);
              if (bg[3] > 0) layers.unshift(bg);
              cur = cur.parentElement;
            }
            return layers.reduce((acc, layer) => blend(layer, acc), [255, 255, 255, 1]);
          };
          const luminance = rgb => {
            const c = rgb.slice(0, 3).map(v => v / 255)
              .map(v => v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
            return c[0] * 0.2126 + c[1] * 0.7152 + c[2] * 0.0722;
          };
          const fg = parseRgba(getComputedStyle(el).color);
          const bg = effectiveBg(el);
          const l1 = luminance(blend(fg, bg));
          const l2 = luminance(bg);
          return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
        }
        """;

    // Upload a tiny text file on /knowledge so Delete (.button.is-danger.is-light) is rendered
    page.setViewportSize(1440, 900);
    page.navigate(base() + "/knowledge");
    page.locator("input[type='file']")
        .setInputFiles(
            new FilePayload(
                "contrast-audit.txt",
                "text/plain",
                "Knowledge contrast audit fixture.".getBytes(StandardCharsets.UTF_8)));
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Upload").setExact(true))
        .click();
    Locator deleteButton = page.locator(".button.is-danger.is-light").first();
    deleteButton.waitFor();

    for (String theme : List.of("light", "dark")) {
      page.setViewportSize(1440, 900);
      page.navigate(base() + "/settings?section=permissions");
      page.locator("[data-theme-choice='" + theme + "']").click();
      assertThat(page.locator("html")).hasAttribute("data-theme", theme);

      // 1. /knowledge: Delete button rest & hover contrast >= 4.5:1 + solid danger confirm rest &
      // hover contrast + .select wrapper alignment + axe
      page.navigate(base() + "/knowledge");
      assertThat(page.locator("html")).hasAttribute("data-theme", theme);
      deleteButton.waitFor();
      double deleteContrast = ((Number) deleteButton.evaluate(contrastFn)).doubleValue();
      assertThat(deleteContrast)
          .as("Knowledge Delete button rest contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      deleteButton.hover();
      assertThat(((Number) deleteButton.evaluate(contrastFn)).doubleValue())
          .as("Knowledge Delete button hover contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      deleteButton.click();
      Locator confirmDeleteButton = page.locator(".button.is-danger:not(.is-light)").first();
      confirmDeleteButton.waitFor();
      Locator retryButton =
          page.locator(".knowledge-row")
              .first()
              .getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Retry"));
      assertThat(Math.abs(deleteButton.boundingBox().y - retryButton.boundingBox().y))
          .as("Expanded Delete button stays top-aligned with Retry in %s mode", theme)
          .isLessThanOrEqualTo(4.0);
      assertThat(((Number) confirmDeleteButton.evaluate(contrastFn)).doubleValue())
          .as("Knowledge Confirm Delete solid danger rest contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      confirmDeleteButton.hover();
      assertThat(((Number) confirmDeleteButton.evaluate(contrastFn)).doubleValue())
          .as("Knowledge Confirm Delete solid danger hover contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(captureDir.resolve("knowledge-confirm-" + theme + "-1440.png"))
              .setFullPage(true));
      deleteButton.click();
      Boolean selectAligned =
          (Boolean)
              page.evaluate(
                  """
                  () => {
                    const wrappers = Array.from(document.querySelectorAll('.select:not(.is-multiple)'));
                    if (wrappers.length === 0) return true;
                    return wrappers.every(wrapper => {
                      const sel = wrapper.querySelector('select');
                      if (!sel) return true;
                      const wh = wrapper.getBoundingClientRect().height;
                      const sh = sel.getBoundingClientRect().height;
                      return Math.abs(wh - sh) <= 1.5 && getComputedStyle(wrapper).overflow === 'hidden';
                    });
                  }
                  """);
      assertThat(selectAligned)
          .as(".select wrapper height alignment & overflow in %s mode", theme)
          .isTrue();
      assertThat(new AxeBuilder(page).analyze().getViolations())
          .as("Axe violations on /knowledge in %s mode", theme)
          .isEmpty();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(captureDir.resolve("knowledge-" + theme + "-1440.png"))
              .setFullPage(true));

      // 2. /chat: Execution Inspector active vs inactive tab visual distinction + contrast
      page.navigate(base() + "/chat");
      Locator inspectorToggle = page.locator(".inspector-toggle");
      inspectorToggle.waitFor();
      if ("false".equals(inspectorToggle.getAttribute("aria-expanded"))) {
        inspectorToggle.click();
      }
      Locator activeTab =
          page.locator(".chat-inspector [role='tablist'] .zalava-button[aria-selected='true']")
              .first();
      Locator inactiveTab =
          page.locator(".chat-inspector [role='tablist'] .zalava-button[aria-selected='false']")
              .first();
      activeTab.waitFor();
      inactiveTab.waitFor();
      String activeBg = (String) activeTab.evaluate("el => getComputedStyle(el).backgroundColor");
      String inactiveBg =
          (String) inactiveTab.evaluate("el => getComputedStyle(el).backgroundColor");
      assertThat(activeBg)
          .as("Inspector active vs inactive tab background distinction in %s mode", theme)
          .isNotEqualTo(inactiveBg);
      assertThat(((Number) activeTab.evaluate(contrastFn)).doubleValue())
          .as("Inspector active tab contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      assertThat(((Number) inactiveTab.evaluate(contrastFn)).doubleValue())
          .as("Inspector inactive tab contrast in %s mode", theme)
          .isGreaterThanOrEqualTo(4.5);
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(captureDir.resolve("chat-inspector-" + theme + "-1440.png")));

      // 3. /modules/surface & /zalava/accounts/permissions/surface screenshots + axe
      page.navigate(base() + "/modules/surface");
      page.locator("[data-trusted-surface='true'][data-surface-kind='module-list']").waitFor();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(captureDir.resolve("modules-surface-" + theme + "-1440.png"))
              .setFullPage(true));

      page.navigate(base() + "/zalava/accounts/permissions/surface");
      page.locator("[data-trusted-surface='true'][data-surface-kind='role-permissions']").waitFor();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(captureDir.resolve("permissions-surface-" + theme + "-1440.png"))
              .setFullPage(true));
    }

    // Tablet (768x1024) & phone (390x844) overflow checks on /knowledge
    page.setViewportSize(768, 1024);
    page.navigate(base() + "/knowledge");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .as("No horizontal overflow on /knowledge at 768px")
        .isEqualTo(true);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("knowledge-dark-768.png"))
            .setFullPage(true));

    page.setViewportSize(390, 844);
    page.navigate(base() + "/knowledge");
    assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
        .as("No horizontal overflow on /knowledge at 390px")
        .isEqualTo(true);
    page.screenshot(
        new Page.ScreenshotOptions()
            .setPath(captureDir.resolve("knowledge-dark-390.png"))
            .setFullPage(true));
  }

  @Test
  void assistantPrimaryLanguageSettingPersistsAndRendersCleanlyAcrossViewportsAndThemes()
      throws Exception {
    Path captures = Files.createDirectories(Path.of("build/browser-acceptance"));
    page.navigate(base() + "/settings?section=assistant");
    assertThat(page.locator("#language-heading")).hasText("Primary language");
    assertThat(page.locator("#primary-language")).hasValue("en");
    assertThat(page.getByText("Default (en)")).isVisible();

    page.locator("#primary-language").selectOption("es");
    page.getByRole(
            AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save language").setExact(true))
        .click();
    assertThat(page.getByText("Primary language updated.")).isVisible();
    assertThat(page.locator("#primary-language")).hasValue("es");
    assertThat(page.getByText("Custom (es)")).isVisible();

    try {
      for (String theme : List.of("light", "dark")) {
        for (int[] viewport : new int[][] {{1440, 900}, {768, 1024}, {390, 844}}) {
          page.setViewportSize(viewport[0], viewport[1]);
          page.locator("html").evaluate("(root, mode) => root.dataset.theme = mode", theme);
          page.waitForFunction(
              "() => document.getAnimations().every(animation => animation.playState !== 'running')");
          assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
              .as("No horizontal overflow on /settings?section=assistant at %spx", viewport[0])
              .isEqualTo(true);
          assertThat(new AxeBuilder(page).analyze().getViolations()).isEmpty();
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setFullPage(true)
                  .setPath(
                      captures.resolve("settings-language-" + theme + "-" + viewport[0] + ".png")));
        }
      }
    } finally {
      page.locator("#primary-language").selectOption("en");
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save language").setExact(true))
          .click();
    }
  }

  private String base() {
    return "http://127.0.0.1:" + port;
  }

  private static ChatModel scriptedModel() {
    return new ChatModel() {
      public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
      }

      public ChatResponse call(Prompt prompt) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage("Scripted UI reply"))));
      }

      public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.just(call(prompt)).delaySubscription(Duration.ofMillis(100));
      }
    };
  }
}
