package org.zalava.web.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Tracing;
import com.microsoft.playwright.options.AriaRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.support.BrowserZalavaAcceptanceTest;
import org.zalava.support.DelegatingTestChatModel;
import org.zalava.tasks.application.port.out.ActorTaskStore;
import org.zalava.tasks.domain.ActorTaskExecutionReference;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Real-browser acceptance for the packaged interactive Zalava conversation surface. It drives the
 * built React bundle over the real WebSocket transport and proves that only server-observed
 * execution state and pending approval details are shown, recovered from Zalava after reconnect,
 * and that an owner decision persists without any client-side policy authority.
 */
@BrowserZalavaAcceptanceTest
class BrowserUiInteractAcceptanceTest {
  private static final Path DIAGNOSTICS = diagnostics();
  private static final String OWNER_LOGIN = "browser-interact-owner-" + UUID.randomUUID();
  private static final String PASSWORD = "BrowserInteractPassword-123";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private ActorTaskStore tasks;
  @Autowired private ZalavaToolApprovalRequests approvals;
  @Autowired private DelegatingTestChatModel testChatModel;

  @BeforeEach
  void prepare() {
    testChatModel.use(mock(ChatModel.class));
    approvals.clear();
    if (accounts.findByLoginName(OWNER_LOGIN).isEmpty()) {
      Account account = accounts.create(OWNER_LOGIN, PASSWORD, AccountRole.MEMBER);
      accounts.changePassword(account.id(), PASSWORD, PASSWORD + "-changed");
      accounts.changePassword(account.id(), PASSWORD + "-changed", PASSWORD);
    }
  }

  @Test
  void rendersReplayedExecutionStateAndDecidesAPendingApproval() throws IOException {
    Account owner = accounts.findByLoginName(OWNER_LOGIN).orElseThrow();
    Actor actor = new Actor(owner.id());

    ActorTaskReference completed = ActorTaskReference.newReference();
    tasks.save(
        actor, completed, task("Completed report", Task.Status.completed, "Report is ready."));
    ActorTaskReference awaiting = ActorTaskReference.newReference();
    tasks.save(
        actor,
        awaiting,
        task("Awaiting report approval", Task.Status.awaiting_human_input, "Write the report."));
    createApproval(owner, actor, awaiting);

    try (Playwright playwright = Playwright.create();
        Browser browser =
            playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        BrowserContext context = browser.newContext()) {
      context
          .tracing()
          .start(
              new Tracing.StartOptions().setScreenshots(true).setSnapshots(true).setSources(true));
      try {
        Page page = context.newPage();
        signIn(page);
        page.navigate(baseUrl() + "/chat");
        page.getByText("Connected").waitFor();
        page.getByText("Permission needed").waitFor();
        page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run")).click();

        page.getByText("Execution completed").waitFor();
        page.getByText("Completed report").waitFor();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Review permissions"))
            .click();
        page.getByText("Permission needed").waitFor();
        page.reload();
        page.getByText("Connected").waitFor();
        page.getByText("Permission needed").waitFor();
        page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run")).click();
        page.getByText("Completed report").waitFor();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Review permissions"))
            .click();
        page.getByText("Permission needed").waitFor();
        assertThat(page.locator("body").innerText()).contains("Write");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Deny")).click();
        page.waitForFunction("() => !document.body.innerText.includes('Permission needed')");
        page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName("Run")).click();
        page.getByText("Execution todo").waitFor();

        page.reload();
        page.getByText("Connected").waitFor();
        page.locator(".inspector-toggle").click();
        page.getByText("Execution todo").waitFor();
        String body = page.locator("body").innerText();
        assertThat(body).contains("Completed report", "Awaiting report approval");
        assertThat(body).doesNotContain("Permission needed", "Allow once");
        assertThat(tasks.get(actor, awaiting).getStatus()).isEqualTo(Task.Status.todo);
      } finally {
        context
            .tracing()
            .stop(new Tracing.StopOptions().setPath(DIAGNOSTICS.resolve("ui-interact-trace.zip")));
      }
    }
  }

  private void createApproval(Account owner, Actor actor, ActorTaskReference reference) {
    ZalavaProvider provider = mock(ZalavaProvider.class);
    ProviderDescriptor descriptor =
        new ProviderDescriptor(
            "browser-interact-provider",
            "test-module",
            "test",
            "Browser interact provider",
            "Test provider",
            "1",
            ProviderCapabilities.toolsOnly(),
            List.of("zalava_backed"),
            Map.of("owner", "self"));
    ZalavaToolDescriptor tool =
        new ZalavaToolDescriptor("write", "Writes scoped data", true, List.of());
    when(provider.descriptor()).thenReturn(descriptor);
    when(provider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(provider.listTools()).thenReturn(List.of(tool));
    when(provider.callTool(eq("write"), any(), any()))
        .thenReturn(ZalavaOperationResult.success(Map.of("written", true)));
    approvals.create(
        provider,
        tool,
        new InvocationContext(
            owner.id().toString(),
            false,
            Map.of(
                "accountRole",
                "MEMBER",
                ZalavaToolApprovalRequests.ACTOR_TASK_REFERENCE,
                new ActorTaskExecutionReference(actor, reference).encode())),
        JsonNodeFactory.instance.objectNode());
  }

  private void signIn(Page page) {
    page.navigate(baseUrl() + "/login");
    page.locator("input[name=username]").fill(OWNER_LOGIN);
    page.locator("input[name=password]").fill(PASSWORD);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + port;
  }

  private static Task task(String name, Task.Status status, String description) {
    return new Task(null, name, Instant.now(), status, description);
  }

  private static Path diagnostics() {
    try {
      return Files.createDirectories(Path.of("build", "browser-acceptance"));
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }
}
