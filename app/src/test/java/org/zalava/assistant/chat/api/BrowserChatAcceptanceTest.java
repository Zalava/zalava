package org.zalava.assistant.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Tracing;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.junit.UsePlaywright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.SameSiteAttribute;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
import org.zalava.assistant.conversation.application.port.in.ActorConversations;
import org.zalava.assistant.conversation.application.port.in.ConversationContinuation;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationMessage;
import org.zalava.assistant.conversation.domain.ConversationOrigin;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.port.in.ChannelIdentityLinks;
import org.zalava.identity.channels.domain.ChannelOperationScope;
import org.zalava.identity.channels.domain.ExternalChannelIdentity;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Real-browser foundation for the Zalava chat entry point. The only substituted boundary is the
 * model: the HTTP server, JTE assets, WebSocket transport and conversation persistence all run
 * exactly as they do in Zalava.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import({
  ChatControllerComponentTest.ChatModelTestConfiguration.class,
  BrowserChatAccountConfiguration.class
})
class BrowserChatAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  static final String LOGIN = "browser-test-" + UUID.randomUUID();

  @LocalServerPort private int port;

  @Autowired private AccountLifecycle accounts;
  @Autowired private ZalavaToolApprovalRequests approvalRequests;

  @Autowired private ChannelIdentityLinks links;

  @Autowired private ConversationContinuation continuation;

  @Autowired
  @Qualifier("actorConversations")
  private ActorConversations conversations;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> LOGIN);
    registry.add("zalava.accounts.bootstrap-password", () -> "BrowserTestPassword-123");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("spring.ai.model.chat", () -> "openai");
    registry.add("spring.ai.openai.api-key", () -> "local-scripted-model");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void realPendingApprovalRevealsItsTabAndPreservesDraftWithReadableArguments(Browser browser)
      throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      Actor actor = signInDisposableMember(page);
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
        settleChatNavigation(page);
        var workspace =
            page.getByRole(
                AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Workspace details"));
        if (!"true".equals(workspace.getAttribute("aria-expanded"))) workspace.click();
        page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run").setExact(true))
            .click();
        var provider = mock(ZalavaProvider.class);
        when(provider.descriptor())
            .thenReturn(
                new ProviderDescriptor(
                    "browser-provider",
                    "browser-module",
                    "test",
                    "Web services",
                    "Fixture",
                    "1",
                    null,
                    List.of(),
                    Map.of()));
        String conversation = activeConversationId(page);
        var request =
            approvalRequests.create(
                provider,
                new ZalavaToolDescriptor("runContainer", "Create a service", true),
                new InvocationContext(
                    actor.accountId().toString(),
                    false,
                    Map.of(
                        "accountRole",
                        "MEMBER",
                        "permissionPolicyChannel",
                        "web",
                        "conversationId",
                        new ActorConversationId(actor, new ConversationReference(conversation))
                            .value())),
                JsonNodeFactory.instance
                    .objectNode()
                    .put("name", "sample-web")
                    .put("image", "nginx:alpine")
                    .put("apiKey", "must-stay-secret"));
        // Completing a real Chat turn publishes current, owner-scoped permissions.
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details"))
            .click();
        page.locator("#message").fill("what time is it now");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Pending permission"))
            .waitFor();
        Locator approvalCard =
            page.locator(
                "[data-trusted-approval='true'][data-request-id='" + request.requestId() + "']");
        PlaywrightAssertions.assertThat(approvalCard).isVisible();
        assertThat(approvalCard.locator(".approval-fields").innerText())
            .contains("sample-web", "nginx:alpine", "[REDACTED]")
            .doesNotContain("must-stay-secret");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-approval-" + width + ".png"))
                .setFullPage(true));
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Deny").setExact(true))
            .click();
        page.getByText("Permission denied; operation was not run.").first().waitFor();
        assertThat(approvalRequests.get(request.requestId()).decision())
            .isEqualTo(ZalavaToolApprovalRequests.Decision.DENIED);
        page.locator("#message").fill("unsent draft " + width);
        workspace.click();
        page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run").setExact(true))
            .click();
        if (width >= 1024) {
          page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("File options"))
              .click();
          var menuBounds = page.locator(".composer-options-menu").boundingBox();
          assertThat(menuBounds.x).isGreaterThanOrEqualTo(0);
          assertThat(menuBounds.x + menuBounds.width).isLessThanOrEqualTo((double) width);
          page.screenshot(
              new Page.ScreenshotOptions()
                  .setPath(
                      Path.of(
                          "build/browser-acceptance/chat-file-options-workspace-"
                              + width
                              + ".png")));
          page.keyboard().press("Escape");
        }
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Close details"))
            .click();
        assertThat(page.locator("#message").inputValue()).isEqualTo("unsent draft " + width);
      }
    }
  }

  @Test
  void compactComposerAndMessagesKeepTablesReadableAcrossViewports(Browser browser)
      throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signInDisposableMember(page);
      page.locator("#message").fill("container response table");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.waitForFunction(
          "document.querySelector('.messages').getAttribute('aria-busy') === 'false'");
      PlaywrightAssertions.assertThat(page.locator(".message.assistant table")).hasCount(1);
      PlaywrightAssertions.assertThat(page.locator(".message.assistant th"))
          .hasText(new String[] {"Container", "Image", "Status", "Ports"});
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
        settleChatNavigation(page);
        page.locator("#message").fill("Short draft");
        double gap =
            page.locator(".message.assistant").last().boundingBox().y
                - (page.locator(".message.user").last().boundingBox().y
                    + page.locator(".message.user").last().boundingBox().height);
        assertThat(gap).isBetween(10.0, 16.0);
        assertThat(page.locator("#message").boundingBox().height).isLessThan(70);
        assertThat(page.locator("[data-testid=composer]").boundingBox().height).isLessThan(125);
        assertThat(page.locator("#message").getAttribute("aria-label")).isEqualTo("Message Zalava");
        assertThat(page.locator(".message.user").last().boundingBox().x)
            .isGreaterThan(page.locator(".message.assistant").last().boundingBox().x);
        assertThat(
                page.locator(".message.assistant")
                    .last()
                    .evaluate("e => getComputedStyle(e).backgroundColor"))
            .isEqualTo("rgba(0, 0, 0, 0)");
        assertThat(
                page.locator(".message.assistant")
                    .last()
                    .evaluate("e => getComputedStyle(e).boxShadow"))
            .isEqualTo("none");
        assertThat(
                page.locator(".message.user")
                    .last()
                    .evaluate("e => getComputedStyle(e).backgroundColor"))
            .isNotEqualTo("rgba(0, 0, 0, 0)");
        assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
            .isEqualTo(true);
        if (width == 390) {
          page.getByText("Scroll for more columns →").waitFor();
          page.locator(".answer-table").focus();
          page.keyboard().press("ArrowRight");
          page.waitForFunction("document.querySelector('.answer-table').scrollLeft > 0");
          page.locator(".answer-table").evaluate("element => element.scrollLeft = 0");
          page.locator("#message").focus();
        }
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-compact-" + width + ".png"))
                .setFullPage(true));
        page.locator(".answer-details-toggle").last().click();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-evidence-" + width + ".png"))
                .setFullPage(true));
        page.getByRole(
                AriaRole.BUTTON,
                new Page.GetByRoleOptions().setName("Close details").setExact(true))
            .click();
        page.locator("#message").fill("Line one\nLine two\nLine three\nLine four\nLine five");
        assertThat(page.locator("#message").boundingBox().height).isGreaterThan(70);
        page.locator("#message").focus();
        page.keyboard().press("Tab");
        assertThat(page.evaluate("document.activeElement.getAttribute('aria-label')"))
            .isEqualTo("File options");
        page.keyboard().press("Enter");
        var menu = page.locator(".composer-options-menu");
        var bounds = menu.boundingBox();
        assertThat(bounds.x).isGreaterThanOrEqualTo(0);
        assertThat(bounds.x + bounds.width).isLessThanOrEqualTo((double) width);
        PlaywrightAssertions.assertThat(
                menu.getByRole(
                    AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Attach files")))
            .isVisible();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-file-options-" + width + ".png")));
        page.getByText("Alt+↑/↓ recalls sent messages.", new Page.GetByTextOptions().setExact(true))
            .waitFor();
        page.keyboard().press("Escape");
        assertThat(page.locator("#message").inputValue()).contains("Line five");
      }
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
          .click();
      page.locator("#message").fill("fail chat");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(page.locator(".message.assistant.failure")).isVisible();
      for (int width : new int[] {1440, 768, 390}) {
        page.setViewportSize(width, width == 390 ? 844 : width == 768 ? 1024 : 900);
        settleChatNavigation(page);
        assertThat(
                page.locator(".message.assistant.failure")
                    .evaluate("e => getComputedStyle(e).backgroundColor"))
            .isNotEqualTo("rgba(0, 0, 0, 0)");
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-failure-" + width + ".png")));
      }
    }
  }

  @Test
  void sendsAStreamingChatTurnAndKeepsItAfterReload(Browser browser) throws IOException {
    Path diagnosticDirectory = Files.createDirectories(Path.of("build", "browser-acceptance"));
    try (BrowserContext context = browser.newContext()) {
      context
          .tracing()
          .start(
              new Tracing.StartOptions().setScreenshots(true).setSnapshots(true).setSources(true));
      try {
        Page page = context.newPage();
        List<String> outboundFrames = new CopyOnWriteArrayList<>();
        page.onWebSocket(socket -> socket.onFrameSent(frame -> outboundFrames.add(frame.text())));
        var loginPage = page.navigate("http://127.0.0.1:" + port + "/login");
        assertThat(loginPage.headerValue("set-cookie")).contains("XSRF-TOKEN=", "SameSite=Lax");
        page.locator("input[name=username]").fill(LOGIN);
        page.locator("input[name=password]").fill("BrowserTestPassword-123");
        var loginResponse =
            page.waitForResponse(
                response ->
                    response.url().endsWith("/login") && response.request().method().equals("POST"),
                () ->
                    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in"))
                        .click());
        assertThat(
                loginResponse
                    .headerValue("set-cookie")
                    .lines()
                    .filter(cookie -> cookie.startsWith("JSESSIONID=")))
            .singleElement()
            .asString()
            .contains("SameSite=Lax", "HttpOnly");
        assertThat(page.url()).endsWith("/account/password");
        page.locator("input[name=currentPassword]").fill("BrowserTestPassword-123");
        page.locator("input[name=replacementPassword]").fill("BrowserTestPassword-456");
        page.locator("input[name=passwordConfirmation]").fill("BrowserTestPassword-456");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Change password"))
            .click();
        page.navigate("http://127.0.0.1:" + port + "/chat");
        assertThat(page.url()).endsWith("/chat");
        page.locator("#message").waitFor();
        page.getByText("Connected").waitFor();
        assertThat(context.cookies())
            .filteredOn(
                cookie -> cookie.name.equals("JSESSIONID") || cookie.name.equals("XSRF-TOKEN"))
            .hasSize(2)
            .allSatisfy(cookie -> assertThat(cookie.sameSite).isEqualTo(SameSiteAttribute.LAX));
        assertThat(context.cookies())
            .filteredOn(cookie -> cookie.name.equals("JSESSIONID"))
            .allSatisfy(cookie -> assertThat(cookie.httpOnly).isTrue());
        assertThat(context.cookies())
            .filteredOn(cookie -> cookie.name.equals("XSRF-TOKEN"))
            .allSatisfy(cookie -> assertThat(cookie.httpOnly).isFalse());
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send"))
            .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        page.locator("#message").fill("what time is it now");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        assertThat(outboundFrames)
            .anySatisfy(frame -> assertThat(frame).contains("chat.send", "what time is it now"));

        page.locator(".messages .answer-content").getByText("12:34:56Z").waitFor();
        assertThat(page.locator("body").innerText()).contains("what time is it now", "12:34:56Z");

        page.reload();
        page.locator(".messages .answer-content").getByText("12:34:56Z").waitFor();
        assertThat(page.locator("body").innerText()).contains("what time is it now");

        String originalConversation = activeConversationId(page);
        page.locator("#message").fill("first shell prompt");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        page.locator(".messages").getByText("first shell prompt").waitFor();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
            .click();
        page.waitForFunction(
            "() => document.querySelectorAll('.conversation-item[data-conversation-id]').length === 2");
        String newConversation = activeConversationId(page);
        assertThat(newConversation).isNotEqualTo(originalConversation);
        selectConversationFromSidebar(page, originalConversation);
        page.locator(".messages").getByText("first shell prompt").waitFor();

        page.locator("#message").fill("unfinished draft");
        page.locator("#message").press("Alt+ArrowUp");
        assertThat(page.locator("#message").inputValue()).isEqualTo("first shell prompt");
        page.locator("#message").press("Alt+ArrowDown");
        assertThat(page.locator("#message").inputValue()).isEqualTo("unfinished draft");

        page.locator("#message").fill("render markdown");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        page.locator(".messages").getByText("Bold result").waitFor();
        assertThat(page.locator("pre code").innerText()).contains("System.out.println");

        page.locator("#message").fill("slow response");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        page.getByText("Zalava is responding…").waitFor();
        page.locator(".messages").getByText("Eventually complete.").waitFor();
        assertThat(page.getByText("Zalava is responding…").isHidden()).isTrue();

        page.locator("#message").fill("fail chat");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        page.getByRole(AriaRole.ALERT)
            .getByText("Zalava could not complete that request")
            .waitFor();
        assertThat(page.locator(".messages").getAttribute("aria-busy")).isEqualTo("false");

        page.setViewportSize(375, 667);
        assertThat(page.locator(".conversation-sidebar-toggle").isVisible()).isTrue();
        assertThat(page.locator("#message").isVisible()).isTrue();
        assertThat(
                page.getByRole(
                        AriaRole.BUTTON, new Page.GetByRoleOptions().setName("New conversation"))
                    .isVisible())
            .isTrue();

        var actor = new Actor(accounts.findByLoginName(LOGIN).orElseThrow().id());
        var identity = new ExternalChannelIdentity("telegram", "browser-continuation");
        var link = links.link(actor, identity, ChannelOperationScope.of("chat:send"));
        var source =
            continuation.channelConversation(
                actor,
                new ConversationOrigin(
                    "telegram", identity.subject(), "private-browser-chat", true));
        var sourceMessages =
            List.of(
                new ConversationMessage(ConversationMessage.Role.USER, "Channel source question"),
                new ConversationMessage(
                    ConversationMessage.Role.ASSISTANT, "Channel source answer"));
        conversations.saveAll(actor, source, sourceMessages);
        page.reload();
        page.getByText("Connected").waitFor();
        selectConversationFromSidebar(page, source.value());
        page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("telegram history"))
            .waitFor();
        PlaywrightAssertions.assertThat(page.locator("#message")).hasCount(0);
        page.locator("#continuation-destination").focus();
        page.locator("#continuation-destination").press("Tab");
        assertThat(page.evaluate("document.activeElement.textContent"))
            .isEqualTo("Continue conversation");
        page.keyboard().press("Enter");
        page.locator("#message").waitFor();
        String targetId = activeConversationId(page);
        assertThat(targetId).isNotEqualTo(source.value());
        page.locator(".messages").getByText("Channel source answer").waitFor();
        page.locator("#message").fill("what time is it now");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
        page.locator(".messages .answer-content").getByText("12:34:56Z").waitFor();
        page.reload();
        page.getByText("Connected").waitFor();
        selectConversationFromSidebar(page, targetId);
        page.locator(".messages .answer-content").getByText("12:34:56Z").waitFor();
        assertThat(conversations.findByReference(actor, source)).isEqualTo(sourceMessages);
        var targetMessages =
            conversations.findByReference(actor, new ConversationReference(targetId));
        assertThat(targetMessages)
            .extracting(ConversationMessage::text)
            .contains("Channel source question", "Channel source answer", "what time is it now")
            .anySatisfy(text -> assertThat(text).contains("12:34:56Z"));
        for (int width : new int[] {375, 768, 1440}) {
          page.setViewportSize(width, 900);
          if (width < 1024) {
            var disclosure =
                page.getByRole(
                    AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Workspace details"));
            if (!"true".equals(disclosure.getAttribute("aria-expanded"))) disclosure.click();
          }
          page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run")).click();
          page.getByText("Recent work for your account").waitFor();
          page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run"))
              .press("ArrowRight");
          assertThat(page.evaluate("document.activeElement.textContent")).isEqualTo("Context");

          page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Context")).click();
          page.getByText("Available knowledge sources").waitFor();
          assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
              .isEqualTo(true);
        }
        links.revoke(actor, link.id());
        page.reload();
        page.getByText("Connected").waitFor();
        selectConversationFromSidebar(page, source.value());
        page.getByText("Continuation is unavailable for this channel identity or destination.")
            .waitFor();
        assertThat(
                page.getByRole(
                        AriaRole.BUTTON,
                        new Page.GetByRoleOptions().setName("Continue conversation"))
                    .count())
            .isZero();
        page.navigate("http://127.0.0.1:" + port + "/settings");
        page.locator("textarea[name=instructions]").fill("Browser acceptance instructions.");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save instructions"))
            .click();
        page.getByText("Workspace instructions updated.").waitFor();
        assertThat(page.locator("textarea[name=instructions]").inputValue())
            .isEqualTo("Browser acceptance instructions.\n");

        page.locator("textarea[name=instructions]").fill("   ");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save instructions"))
            .click();
        page.getByText("Workspace instructions cannot be empty.").waitFor();
        assertThat(page.locator("textarea[name=instructions]").inputValue()).isEqualTo("   ");
      } finally {
        context
            .tracing()
            .stop(
                new Tracing.StopOptions()
                    .setPath(diagnosticDirectory.resolve("chat-tool-trace.zip")));
      }
    }
  }

  @Test
  void userMarkdownHeadingsRemainVisible(Browser browser) throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signInDisposableMember(page);
      page.locator("#message").fill("## A visible formatting heading\n\nA plain sentence.");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.locator(".message.user").last().waitFor();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(Path.of("build/browser-acceptance/chat-heading.png"))
              .setFullPage(true));
      assertThat(page.locator(".message.user").last().innerText())
          .contains("A visible formatting heading", "A plain sentence.");
    }
  }

  @Test
  void firstTokenWaitIsVisibleInsideTheAssistantBubble(Browser browser) throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signInDisposableMember(page);
      for (int width : List.of(390, 768, 1440)) {
        page.setViewportSize(width, 900);
        settleChatNavigation(page);
        page.locator("#message").fill("slow response");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
            .click();
        page.getByText("Zalava is responding…", new Page.GetByTextOptions().setExact(true))
            .waitFor();
        page.locator(".message.assistant").last().scrollIntoViewIfNeeded();
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-first-token-" + width + ".png"))
                .setFullPage(true));
        assertThat(page.locator(".message.assistant").last().getByRole(AriaRole.STATUS).count())
            .isEqualTo(1);
        page.waitForFunction(
            "document.querySelector('.messages').getAttribute('aria-busy') === 'false'");
        assertThat(page.locator(".message.assistant").last().innerText())
            .contains("Eventually complete.");
        assertThat(page.locator(".message.assistant").last().getByRole(AriaRole.STATUS).count())
            .isZero();
      }
    }
  }

  @Test
  void memoryReviewLinkWorksEvenWhenTheModelDoesNotRepeatTheUrl(Browser browser) throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      signInDisposableMember(page);
      page.locator("#message").fill("propose a greeting memory");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText(
              "A memory proposal is ready for your review.",
              new Page.GetByTextOptions().setExact(true))
          .waitFor();
      page.getByRole(
              AriaRole.BUTTON,
              new Page.GetByRoleOptions().setName("Review 1 memory proposal").setExact(true))
          .click();
      page.getByRole(
              AriaRole.LINK, new Page.GetByRoleOptions().setName("Full proposal").setExact(true))
          .waitFor();
      for (int width : List.of(390, 768, 1440)) {
        page.setViewportSize(width, 900);
        settleChatNavigation(page);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-memory-review-" + width + ".png"))
                .setFullPage(true));
        assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
            .isEqualTo(true);
      }
      String href =
          page.getByRole(
                  AriaRole.LINK,
                  new Page.GetByRoleOptions().setName("Full proposal").setExact(true))
              .getAttribute("href");
      page.getByRole(
              AriaRole.LINK, new Page.GetByRoleOptions().setName("Full proposal").setExact(true))
          .click();
      page.locator(href.substring(href.indexOf('#'))).waitFor();
      assertThat(page.locator(href.substring(href.indexOf('#'))).innerText())
          .contains("My preferred greeting is meadow-lamp.", "Awaiting your review");
      page.locator(href.substring(href.indexOf('#'))).locator("[data-action=approve]").click();
      page.getByText("Memory approved and stored.").waitFor();
      page.navigate("http://127.0.0.1:" + port + "/chat");
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      assertThat(
              page.getByRole(
                      AriaRole.LINK,
                      new Page.GetByRoleOptions().setName("Full proposal").setExact(true))
                  .count())
          .isZero();
      page.locator("#message").fill("What greeting do I prefer?");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      // Wait for this turn's response, not an idle state that can precede dispatch.
      PlaywrightAssertions.assertThat(page.locator(".message.user").last())
          .containsText("What greeting do I prefer?");
      PlaywrightAssertions.assertThat(
              page.locator(".message.assistant").last().locator(".answer-content p"))
          .hasText("Hello from the component test model.");
      PlaywrightAssertions.assertThat(page.locator(".messages")).hasAttribute("aria-busy", "false");
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      // Connected acknowledges the transport; history is delivered in a later snapshot.
      PlaywrightAssertions.assertThat(page.locator(".message.user").last().locator("p"))
          .hasText(new String[] {"What greeting do I prefer?"});
    }
  }

  @Test
  void titlesDatesAndUserNamingReplaceIdsAndRestoreTheSelectedConversation(Browser browser)
      throws Exception {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signInDisposableMember(page);
      var current = page.locator(".conversation-current");
      page.waitForFunction(
          "() => (document.querySelector('.conversation-current')?.dataset.activeConversation || '') !== ''");
      assertThat(current.innerText()).contains("New conversation");
      page.locator("#message").fill("Plan the school trip for Tuesday.");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText(
              "Hello from the component test model.", new Page.GetByTextOptions().setExact(true))
          .waitFor();
      page.waitForFunction(
          "() => document.querySelector('.conversation-current')?.textContent.includes('school trip')");
      assertThat(current.innerText()).containsPattern("[0-9]{4}");
      String firstId = activeConversationId(page);
      page.locator(".conversation-options summary").click();
      page.getByLabel("Conversation name", new Page.GetByLabelOptions().setExact(true))
          .fill("School trip planning");
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save name").setExact(true))
          .click();
      page.waitForFunction(
          "() => document.querySelector('.conversation-current')?.textContent.includes('School trip planning')");
      for (int width : new int[] {390, 768, 1440}) {
        page.setViewportSize(width, 900);
        settleChatNavigation(page);
        assertThat(page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"))
            .isEqualTo(true);
        assertThat(
                page.getByLabel("Conversation name", new Page.GetByLabelOptions().setExact(true))
                    .boundingBox()
                    .width)
            .isGreaterThan(100);
        var popover = page.locator(".conversation-options[open] form").boundingBox();
        assertThat(popover.x).isGreaterThanOrEqualTo(0);
        assertThat(popover.x + popover.width).isLessThanOrEqualTo(width + 1.0);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(
                    Path.of(
                        "build/browser-acceptance/chat-conversation-naming-" + width + ".png")));
      }
      page.getByRole(
              AriaRole.BUTTON,
              new Page.GetByRoleOptions().setName("New conversation").setExact(true))
          .click();
      page.waitForFunction(
          "oldId => document.querySelector('.conversation-current')?.dataset.activeConversation !== oldId",
          firstId);
      page.locator("#message").fill("A different later conversation.");
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send").setExact(true))
          .click();
      page.getByText(
              "Hello from the component test model.", new Page.GetByTextOptions().setExact(true))
          .waitFor();
      selectConversationFromSidebar(page, firstId);
      page.getByText(
              "Plan the school trip for Tuesday.", new Page.GetByTextOptions().setExact(true))
          .waitFor();
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      page.getByText(
              "Plan the school trip for Tuesday.", new Page.GetByTextOptions().setExact(true))
          .waitFor();
      assertThat(activeConversationId(page)).isEqualTo(firstId);
      assertThat(current.innerText()).contains("School trip planning").doesNotContain(firstId);
      // Verify desktop sidebar collapse persistence and mobile slide-over drawer + Escape return.
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(Path.of("build/browser-acceptance/chat-sidebar-light-1440.png")));
      var sidebarToggle = page.locator(".conversation-sidebar-toggle");
      sidebarToggle.click();
      PlaywrightAssertions.assertThat(sidebarToggle).hasAttribute("aria-expanded", "false");
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      PlaywrightAssertions.assertThat(sidebarToggle).hasAttribute("aria-expanded", "false");
      sidebarToggle.click();
      PlaywrightAssertions.assertThat(sidebarToggle).hasAttribute("aria-expanded", "true");
      // Verify roving-tabindex listbox ArrowDown navigation on desktop sidebar.
      var activeOption = page.locator(".conversation-item.is-active");
      activeOption.focus();
      page.keyboard().press("ArrowUp");
      PlaywrightAssertions.assertThat(page.locator(".conversation-item:not(.is-active)").first())
          .isFocused();
      page.locator("[data-theme-toggle]").click();
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(Path.of("build/browser-acceptance/chat-sidebar-dark-1440.png")));
      page.setViewportSize(390, 844);
      settleChatNavigation(page);
      sidebarToggle.click();
      PlaywrightAssertions.assertThat(page.locator("#chat-conversations")).isVisible();
      page.waitForFunction(
          "() => Math.abs(document.querySelector('#chat-conversations').getBoundingClientRect().left) < 0.5");
      page.screenshot(
          new Page.ScreenshotOptions()
              .setPath(Path.of("build/browser-acceptance/chat-sidebar-dark-390.png")));
      page.keyboard().press("Escape");
      PlaywrightAssertions.assertThat(sidebarToggle).isFocused();
    }
  }

  @Test
  void waitsForTheInitialSnapshotBeforeConversationActionsAndPreservesChannelSelection(
      Browser browser) {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      Actor actor = signInDisposableMember(page);
      var current = page.locator(".conversation-current");
      PlaywrightAssertions.assertThat(current)
          .hasAttribute("data-active-conversation", Pattern.compile(".+"));
      String remembered = activeConversationId(page);
      var identity =
          new ExternalChannelIdentity("telegram", "delayed-snapshot-" + UUID.randomUUID());
      links.link(actor, identity, ChannelOperationScope.of("chat:send"));
      var source =
          continuation.channelConversation(
              actor,
              new ConversationOrigin("telegram", identity.subject(), "private-delayed-chat", true));
      conversations.saveAll(
          actor,
          source,
          List.of(
              new ConversationMessage(ConversationMessage.Role.USER, "Delayed channel question"),
              new ConversationMessage(
                  ConversationMessage.Role.ASSISTANT, "Delayed channel answer")));
      // Forward real server traffic, but hold snapshots to expose the startup window.
      page.addInitScript(
          """
        window.heldConversationSnapshots = [];
        window.holdConversationSnapshots = true;
        window.releaseConversationSnapshots = () => {
          window.holdConversationSnapshots = false;
          window.heldConversationSnapshots.splice(0).forEach(deliver => deliver());
        };
        const NativeWebSocket = window.WebSocket;
        window.WebSocket = class extends NativeWebSocket {
          set onmessage(handler) {
            super.onmessage = event => {
              if (window.holdConversationSnapshots && JSON.parse(event.data).type === 'conversation.snapshot') {
                window.heldConversationSnapshots.push(() => handler.call(this, event));
              } else handler.call(this, event);
            };
          }
          get onmessage() { return super.onmessage; }
        };
        """);
      page.reload();
      page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
      page.waitForFunction("window.heldConversationSnapshots.length > 0");
      var firstItem = page.locator(".conversation-item").first();
      PlaywrightAssertions.assertThat(firstItem).isDisabled();
      var create =
          page.getByRole(
              AriaRole.BUTTON,
              new Page.GetByRoleOptions().setName("New conversation").setExact(true));
      PlaywrightAssertions.assertThat(create).isDisabled();
      PlaywrightAssertions.assertThat(
              page.getByText(
                  "Loading your conversations…", new Page.GetByTextOptions().setExact(true)))
          .isVisible();
      for (int width : List.of(1440, 768, 390)) {
        page.setViewportSize(width, 900);
        settleChatNavigation(page);
        assertThat(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
            .isEqualTo(true);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(Path.of("build/browser-acceptance/chat-initial-loading-" + width + ".png"))
                .setFullPage(true));
      }
      page.setViewportSize(1440, 900);
      page.evaluate("window.releaseConversationSnapshots()");
      PlaywrightAssertions.assertThat(current).hasAttribute("data-active-conversation", remembered);
      PlaywrightAssertions.assertThat(firstItem).isEnabled();
      PlaywrightAssertions.assertThat(create).isEnabled();
      selectConversationFromSidebar(page, source.value());
      PlaywrightAssertions.assertThat(
              page.getByRole(
                  AriaRole.HEADING, new Page.GetByRoleOptions().setName("telegram history")))
          .isVisible();
      PlaywrightAssertions.assertThat(current)
          .hasAttribute("data-active-conversation", source.value());
      PlaywrightAssertions.assertThat(page.locator("#message")).hasCount(0);
      PlaywrightAssertions.assertThat(
              page.getByText("Delayed channel answer", new Page.GetByTextOptions().setExact(true)))
          .isVisible();
      for (int width : List.of(1440, 768, 390)) {
        page.setViewportSize(width, 900);
        settleChatNavigation(page);
        page.screenshot(
            new Page.ScreenshotOptions()
                .setPath(
                    Path.of(
                        "build/browser-acceptance/chat-initial-channel-ready-" + width + ".png"))
                .setFullPage(true));
      }
    }
  }

  @Test
  void signsOutThroughTheCsrfProtectedFormAndInvalidatesTheSession(Browser browser) {
    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signInDisposableMember(page);
      page.locator("form[action='/logout'] button").click();
      page.waitForURL("**/login?logout");
      page.navigate("http://127.0.0.1:" + port + "/chat");
      assertThat(page.url()).endsWith("/login");
    }
  }

  private String activeConversationId(Page page) {
    page.waitForFunction(
        "() => (document.querySelector('.conversation-current')?.dataset.activeConversation || '') !== ''");
    return page.locator(".conversation-current").getAttribute("data-active-conversation");
  }

  private void selectConversationFromSidebar(Page page, String id) {
    var toggle = page.locator(".conversation-sidebar-toggle");
    if (!"true".equals(toggle.getAttribute("aria-expanded"))) {
      toggle.click();
    }
    page.locator(".conversation-item[data-conversation-id='" + id + "']").click();
  }

  private void settleChatNavigation(Page page) {
    page.waitForFunction(
        """
        () => {
          const menu = document.querySelector('.navbar-menu');
          const animations = document.getAnimations().every(a => a.playState !== 'running');
          if (!animations) return false;
          if (!menu || window.innerWidth > 1024) return true;
          const bounds = menu.getBoundingClientRect();
          return menu.classList.contains('is-active') ? Math.abs(bounds.left) < .5 : bounds.right <= .5;
        }
        """);
  }

  private Actor signInDisposableMember(Page page) {
    String login = "browser-chat-" + UUID.randomUUID();
    var account = accounts.create(login, "BrowserTestPassword-123", AccountRole.MEMBER);
    accounts.changePassword(account.id(), "BrowserTestPassword-123", "BrowserTestPassword-456");
    page.navigate("http://127.0.0.1:" + port + "/login");
    page.locator("input[name=username]").fill(login);
    page.locator("input[name=password]").fill("BrowserTestPassword-456");
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
    page.waitForURL("**/chat");
    page.getByText("Connected", new Page.GetByTextOptions().setExact(true)).waitFor();
    return new Actor(account.id());
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-browser-acceptance-");
      Files.writeString(root.resolve("AGENT.md"), "Browser acceptance test workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }
}
