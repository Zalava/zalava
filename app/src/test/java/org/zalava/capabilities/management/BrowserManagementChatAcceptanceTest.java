package org.zalava.capabilities.management;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.junit.UsePlaywright;
import com.microsoft.playwright.options.AriaRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryContext;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import reactor.core.publisher.Flux;

/**
 * Real-browser acceptance test for MGMT-CHAT-01 read-only self-knowledge and management inspection
 * tools over Zalava's live main-chat WebSocket transport.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@UsePlaywright
@Import(BrowserManagementChatAcceptanceTest.ScriptedManagementModelConfiguration.class)
class BrowserManagementChatAcceptanceTest {

  private static final Path WORKSPACE = workspace();
  private static final String ADMIN_LOGIN = "browser-mgmt-admin-" + UUID.randomUUID();
  private static final String ADMIN_PASS = "MgmtBrowserAdmin-123";

  @LocalServerPort private int port;
  @Autowired private AccountLifecycle accounts;
  @Autowired private ScriptedManagementChatModel model;
  @Autowired private ModuleConfigurations moduleConfigurations;
  @Autowired private MemberToolAccess memberToolAccess;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> ADMIN_LOGIN);
    registry.add("zalava.accounts.bootstrap-password", () -> ADMIN_PASS);
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("spring.ai.model.chat", () -> "openai");
    registry.add("spring.ai.openai.api-key", () -> "local-scripted-model");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void adminAndMemberMainChatTurnsRespectReadOnlyToolVisibilityOverRealWebSocket(Browser browser) {
    model.observedToolNames().clear();

    String adminLogin = "browser-mgmt-admin-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempAdminPass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempAdminPass-123", "AdminBrowserPass-456");

    try (BrowserContext adminContext = browser.newContext()) {
      Page page = adminContext.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, adminLogin, "AdminBrowserPass-456");
      sendMessage(page, "inspect roles");
      PlaywrightAssertions.assertThat(page.getByText("Observed roles: ADMIN, MEMBER")).isVisible();
      assertThat(model.observedToolNames())
          .contains("capabilities_search", "management_modules_list", "management_roles_inspect");
    }

    model.observedToolNames().clear();

    String memberLogin = "browser-mgmt-member-" + UUID.randomUUID();
    var member = accounts.create(memberLogin, "TempMemberPass-123", AccountRole.MEMBER);
    accounts.changePassword(member.id(), "TempMemberPass-123", "MemberBrowserPass-456");

    try (BrowserContext memberContext = browser.newContext()) {
      Page page = memberContext.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, memberLogin, "MemberBrowserPass-456");
      sendMessage(page, "what can zalava do");
      PlaywrightAssertions.assertThat(page.getByText("Visible capability: core:chat")).isVisible();
      assertThat(model.observedToolNames())
          .contains("capabilities_search")
          .noneMatch(name -> name.startsWith("management_"));
    }
  }

  @Test
  void adminChatConfigurationAndLifecycleRequireTrustedApprovalAndPersistOutcome(Browser browser) {
    String adminLogin = "browser-mgmt-write-" + UUID.randomUUID();
    var admin = accounts.create(adminLogin, "TempWritePass-123", AccountRole.ADMIN);
    accounts.changePassword(admin.id(), "TempWritePass-123", "WriteBrowserPass-456");

    try (BrowserContext context = browser.newContext()) {
      Page page = context.newPage();
      page.setViewportSize(1440, 900);
      signIn(page, adminLogin, "WriteBrowserPass-456");

      sendMessage(page, "configure fixture module");
      PlaywrightAssertions.assertThat(
              page.getByText("Approval pending for mgmt-fixture configuration."))
          .isVisible();
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Allow once").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(
              page.getByText("Configuration saved and applied for module mgmt-fixture.")
                  .or(page.getByText("Configuration candidate saved for module mgmt-fixture.")))
          .isVisible();
      assertThat(
              moduleConfigurations
                  .active("mgmt-fixture")
                  .or(() -> moduleConfigurations.candidate("mgmt-fixture")))
          .isPresent()
          .get()
          .satisfies(
              snapshot ->
                  assertThat(snapshot.factories().get("endpoint"))
                      .isEqualTo("https://configured.invalid"));

      sendMessage(page, "disable fixture module");
      PlaywrightAssertions.assertThat(
              page.getByText("Approval pending for mgmt-fixture lifecycle."))
          .isVisible();
      page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Deny").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(
              page.getByText("Permission denied; operation was not run.").first())
          .isVisible();

      sendMessage(page, "suggest fixture permissions");
      PlaywrightAssertions.assertThat(page.getByText("Advisory permission suggestions ready."))
          .isVisible();

      sendMessage(page, "grant fixture tool to member default");
      PlaywrightAssertions.assertThat(
              page.getByText("Approval pending for fixture-provider/read_items."))
          .isVisible();
      page.getByRole(
              AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Allow once").setExact(true))
          .click();
      PlaywrightAssertions.assertThat(
              page.getByText(
                  "Updated MEMBER default for tool fixture-provider/read_items to ALLOW."))
          .isVisible();
      assertThat(memberToolAccess.defaults(admin.id().value().toString()))
          .anySatisfy(
              decision -> {
                assertThat(decision.key())
                    .isEqualTo(
                        new MemberToolAccess.ToolKey(
                            "mgmt-fixture", "fixture-provider", "read_items"));
                assertThat(decision.allowed()).isTrue();
              });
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

  private static void sendMessage(Page page, String message) {
    page.locator("#message").fill(message);
    page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send")).click();
  }

  private static Path workspace() {
    try {
      Path root = Files.createTempDirectory("zalava-browser-mgmt-chat-");
      Files.writeString(root.resolve("AGENT.md"), "Browser management chat workspace.");
      Files.writeString(root.resolve("INFO.md"), "Disposable test environment.");
      return root;
    } catch (IOException ex) {
      throw new ExceptionInInitializerError(ex);
    }
  }

  @TestConfiguration
  static class ScriptedManagementModelConfiguration {
    @Bean
    @Primary
    ScriptedManagementChatModel scriptedManagementChatModel() {
      return new ScriptedManagementChatModel();
    }

    @Bean
    ZalavaModule managementFixtureModule() {
      return new ZalavaModule() {
        @Override
        public ModuleDescriptor descriptor() {
          return new ModuleDescriptor(
              "mgmt-fixture", "1.0.0", "Management Fixture", "Configurable fixture module");
        }

        @Override
        public ModuleConfigurationDescriptor configuration() {
          return new ModuleConfigurationDescriptor(
              Map.of(
                  "type",
                  "object",
                  "required",
                  List.of("endpoint"),
                  "properties",
                  Map.of("endpoint", Map.of("type", "string", "title", "Endpoint"))));
        }

        @Override
        public List<ProviderFactory> providerFactories() {
          ZalavaProvider provider =
              new ZalavaProvider() {
                @Override
                public ProviderDescriptor descriptor() {
                  return new ProviderDescriptor(
                      "fixture-provider",
                      "mgmt-fixture",
                      "fixture",
                      "Fixture Provider",
                      "Read-only fixture provider",
                      "1.0.0",
                      ProviderCapabilities.toolsOnly(),
                      List.of("zalava_backed"),
                      Map.of("domain", "fixture"));
                }

                @Override
                public ProviderCapabilities capabilities() {
                  return ProviderCapabilities.toolsOnly();
                }

                @Override
                public List<ZalavaToolDescriptor> listTools() {
                  return List.of(
                      new ZalavaToolDescriptor(
                          "read_items",
                          "Read fixture items",
                          false,
                          List.of(),
                          Map.of("type", "object")));
                }
              };
          return List.of(
              new ProviderFactory() {
                @Override
                public ProviderFactoryDescriptor descriptor() {
                  return new ProviderFactoryDescriptor(
                      "fixture-factory",
                      "mgmt-fixture",
                      "fixture",
                      "Fixture Factory",
                      "Fixture provider factory");
                }

                @Override
                public List<ZalavaProvider> createProviders(ProviderFactoryContext context) {
                  return List.of(provider);
                }
              });
        }
      };
    }
  }

  static final class ScriptedManagementChatModel implements ChatModel {
    private final List<String> observedTools = new CopyOnWriteArrayList<>();
    private final ChatOptions defaultOptions = ToolCallingChatOptions.builder().build();

    List<String> observedToolNames() {
      return observedTools;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
      if (prompt.getOptions() instanceof ToolCallingChatOptions toolOptions) {
        toolOptions.getToolCallbacks().stream()
            .map(cb -> cb.getToolDefinition().name())
            .forEach(observedTools::add);
      }
      if (prompt.getLastUserOrToolResponseMessage() instanceof ToolResponseMessage toolResponse) {
        String data = toolResponse.getResponses().getFirst().responseData();
        if (data.contains("\"PENDING_APPROVAL\"")
            && data.contains("management_modules_configure")) {
          return textResponse("Approval pending for mgmt-fixture configuration.");
        }
        if (data.contains("\"PENDING_APPROVAL\"")
            && data.contains("management_modules_lifecycle")) {
          return textResponse("Approval pending for mgmt-fixture lifecycle.");
        }
        if (data.contains("\"advisoryOnly\":true") && data.contains("read_items")) {
          return textResponse("Advisory permission suggestions ready.");
        }
        if (data.contains("\"PENDING_APPROVAL\"")
            && data.contains("management_permissions_tool_access")) {
          return textResponse("Approval pending for fixture-provider/read_items.");
        }
        if (data.contains("\"rolesAndPermissions\"")
            && data.contains("\"ADMIN\"")
            && data.contains("\"MEMBER\"")) {
          return textResponse("Observed roles: ADMIN, MEMBER");
        }
        if (data.contains("\"core:chat\"")) {
          return textResponse("Visible capability: core:chat");
        }
        return textResponse("Tool response: " + data);
      }
      String input = originalUserInput(prompt);
      if (input.contains("inspect roles")) {
        return toolCall("management_roles_inspect", "{}");
      }
      if (input.contains("what can zalava do")) {
        return toolCall("capabilities_search", "{\"query\":\"chat\",\"limit\":5}");
      }
      if (input.contains("configure fixture module")) {
        return toolCall(
            "management_modules_configure",
            "{\"moduleId\":\"mgmt-fixture\",\"values\":{\"endpoint\":\"https://configured.invalid\"}}");
      }
      if (input.contains("disable fixture module")) {
        return toolCall(
            "management_modules_lifecycle",
            "{\"moduleId\":\"mgmt-fixture\",\"action\":\"DISABLE\"}");
      }
      if (input.contains("suggest fixture permissions")) {
        return toolCall("management_permissions_suggest", "{\"moduleId\":\"mgmt-fixture\"}");
      }
      if (input.contains("grant fixture tool to member default")) {
        return toolCall(
            "management_permissions_tool_access",
            "{\"moduleId\":\"mgmt-fixture\",\"providerId\":\"fixture-provider\",\"toolName\":\"read_items\",\"target\":\"MEMBER_DEFAULT\",\"decision\":\"ALLOW\"}");
      }
      return textResponse("Ready.");
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
      return Flux.just(call(prompt));
    }

    @Override
    public ChatOptions getOptions() {
      return defaultOptions;
    }

    private static String originalUserInput(Prompt prompt) {
      return prompt.getInstructions().stream()
          .filter(UserMessage.class::isInstance)
          .map(UserMessage.class::cast)
          .reduce((first, second) -> second)
          .map(message -> message.getText().lines().findFirst().orElse(""))
          .orElse("");
    }

    private static ChatResponse textResponse(String text) {
      return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse toolCall(String toolName, String arguments) {
      AssistantMessage.ToolCall call =
          new AssistantMessage.ToolCall("call-" + toolName, "function", toolName, arguments);
      AssistantMessage message =
          AssistantMessage.builder()
              .content("")
              .properties(Map.of())
              .toolCalls(List.of(call))
              .build();
      return new ChatResponse(List.of(new Generation(message)));
    }
  }
}
