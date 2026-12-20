package org.zalava.assistant.models.configuration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.observation.ObservationRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.anthropic.autoconfigure.AnthropicChatAutoConfiguration;
import org.springframework.ai.model.bedrock.converse.autoconfigure.BedrockConverseProxyChatAutoConfiguration;
import org.springframework.ai.model.deepseek.autoconfigure.DeepSeekChatAutoConfiguration;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiChatAutoConfiguration;
import org.springframework.ai.model.mistralai.autoconfigure.MistralAiChatAutoConfiguration;
import org.springframework.ai.model.ollama.autoconfigure.OllamaApiAutoConfiguration;
import org.springframework.ai.model.ollama.autoconfigure.OllamaChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiCommonProperties;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import org.zalava.assistant.models.configuration.adapter.out.filesystem.ModelProviderStore;
import org.zalava.assistant.models.configuration.adapter.out.spring.ModelProviderEnvironmentPostProcessor;
import org.zalava.assistant.models.configuration.adapter.out.spring.SpringAiChatClientFactory;
import org.zalava.assistant.models.configuration.application.ModelProviderConfiguration;
import org.zalava.assistant.models.configuration.domain.ChatProviderCatalog;

/**
 * Initializes actual packaged Spring AI clients from saved settings, never injected model mocks.
 */
class ModelProviderRuntimeTest {
  @TempDir Path root;

  ApplicationContextRunner runner(Path workspace) {
    return new ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                OpenAiChatAutoConfiguration.class,
                AnthropicChatAutoConfiguration.class,
                OllamaApiAutoConfiguration.class,
                OllamaChatAutoConfiguration.class,
                GoogleGenAiChatAutoConfiguration.class,
                MistralAiChatAutoConfiguration.class,
                DeepSeekChatAutoConfiguration.class,
                BedrockConverseProxyChatAutoConfiguration.class))
        .withBean(ToolCallingManager.class, () -> DefaultToolCallingManager.builder().build())
        .withSystemProperties("aws.region=us-east-1", "aws.disableEc2Metadata=true")
        .withPropertyValues("spring.ai.model.chat=unknown", "agent.workspace=" + workspace.toUri())
        .withInitializer(
            context ->
                new ModelProviderEnvironmentPostProcessor()
                    .postProcessEnvironment(context.getEnvironment(), new SpringApplication()));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "openai",
        "anthropic",
        "ollama",
        "google-genai",
        "mistral",
        "deepseek",
        "bedrock-converse",
        "google-vertex",
        "microsoft-foundry",
        "github-models",
        "groq",
        "nvidia",
        "perplexity",
        "minimax",
        "openai-compatible"
      })
  void restartLoadsExactlyTheSelectedNativeChatIntegration(String id) throws Exception {
    Path workspace = root.resolve("workspace");
    var values = ModelProviderConfigurationTest.valid(ChatProviderCatalog.require(id));
    if (id.equals("bedrock-converse")) {
      values.put("accessKey", "fixture-key");
      values.put("secretKey", "fixture-secret");
    }
    if (id.equals("google-vertex")) {
      Path credentials = root.resolve("fixture-google.json");
      Files.writeString(
          credentials,
          "{\"type\":\"authorized_user\",\"client_id\":\"fixture\",\"client_secret\":\"fixture\",\"refresh_token\":\"fixture\"}");
      values.put("credentialsUri", credentials.toUri().toString());
    }
    var environment = new MockEnvironment();
    new ModelProviderConfiguration(new ModelProviderStore(workspace), environment::getProperty)
        .save(id, values);
    var factory =
        new SpringAiChatClientFactory(
            environment,
            DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build(),
            ObservationRegistry.NOOP);
    var candidate =
        factory.create(
            ModelProviderConfiguration.runtimeProperties(new ModelProviderStore(workspace).read()));
    try {
      assertThat(candidate.chatClient()).isNotNull();
    } finally {
      candidate.close().run();
    }
    runner(workspace)
        .run(
            context -> {
              assertThat(context).hasNotFailed().hasSingleBean(ChatModel.class);
              assertThat(context.getEnvironment().getProperty("spring.ai.model.chat"))
                  .isEqualTo(ChatProviderCatalog.require(id).runtimeId());
              assertThat(context.getBean(ChatModel.class).getOptions().getModel())
                  .isEqualTo("test-model");
            });
  }

  @Test
  void liveClientDoesNotInheritAStartupEndpointOrCredentialOverride() throws Exception {
    WireMockServer server = new WireMockServer(0);
    server.start();
    try {
      String response =
          "{\"id\":\"fixture\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"new-model\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"New endpoint\"},\"finish_reason\":\"stop\"}]}";
      server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(okJson(response)));
      server.stubFor(
          post(urlEqualTo("/old/chat/completions"))
              .willReturn(okJson(response.replace("New endpoint", "Old endpoint"))));
      var environment =
          new MockEnvironment()
              .withProperty("spring.ai.openai.chat.base-url", server.baseUrl() + "/old")
              .withProperty("spring.ai.openai.chat.api-key", "old-startup-key");
      var store = new ModelProviderStore(root.resolve("isolated-client"));
      new ModelProviderConfiguration(store, environment::getProperty)
          .save(
              "openai-compatible",
              Map.of(
                  "model", "new-model", "apiKey", "new-key", "baseUrl", server.baseUrl() + "/v1"));
      var factory =
          new SpringAiChatClientFactory(
              environment,
              DefaultSessionService.builder()
                  .sessionRepository(InMemorySessionRepository.builder().build())
                  .build(),
              ObservationRegistry.NOOP);
      var candidate = factory.create(ModelProviderConfiguration.runtimeProperties(store.read()));
      try {
        assertThat(
                candidate
                    .chatClient()
                    .prompt("Hello new endpoint")
                    .advisors(
                        advisors ->
                            advisors.param(
                                SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, "generation-test"))
                    .call()
                    .content())
            .isEqualTo("New endpoint");
      } finally {
        candidate.close().run();
      }
      server.verify(
          postRequestedFor(urlEqualTo("/v1/chat/completions"))
              .withHeader("Authorization", equalTo("Bearer new-key"))
              .withRequestBody(matchingJsonPath("$.model", equalTo("new-model"))));
      server.verify(0, postRequestedFor(urlEqualTo("/old/chat/completions")));
    } finally {
      server.stop();
    }
  }

  @Test
  void selectedOpenAiCompatibleEndpointReceivesTheSavedModelAndReturnsARealResponse()
      throws Exception {
    WireMockServer server = new WireMockServer(0);
    server.start();
    try {
      server.stubFor(
          post(urlEqualTo("/v1/chat/completions"))
              .willReturn(
                  okJson(
                      """
          {"id":"fixture","object":"chat.completion","created":1,"model":"fixture-model",
           "choices":[{"index":0,"message":{"role":"assistant","content":"Fixture response"},"finish_reason":"stop"}]}
          """)));
      Path workspace = root.resolve("workspace");
      var environment = new MockEnvironment();
      new ModelProviderConfiguration(new ModelProviderStore(workspace), environment::getProperty)
          .save(
              "openai-compatible",
              Map.of(
                  "model",
                  "fixture-model",
                  "apiKey",
                  "fixture-key",
                  "baseUrl",
                  server.baseUrl() + "/v1"));
      runner(workspace)
          .run(
              context -> {
                assertThat(context).hasNotFailed().hasSingleBean(ChatModel.class);
                assertThat(context.getBean(OpenAiCommonProperties.class).getApiKey())
                    .isEqualTo("fixture-key");
                assertThat(context.getBean(OpenAiChatProperties.class).getApiKey()).isNull();
                assertThat(context.getBean(ChatModel.class).call("Hello fixture"))
                    .isEqualTo("Fixture response");
              });
      server.verify(
          postRequestedFor(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(matchingJsonPath("$.model", equalTo("fixture-model")))
              .withHeader("Authorization", equalTo("Bearer fixture-key")));
    } finally {
      server.stop();
    }
  }

  @Test
  void liveClientBoundsRunawayToolLoopsAndReturnsErrorResponseInsteadOfThrowing() throws Exception {
    WireMockServer server = new WireMockServer(0);
    server.start();
    try {
      String toolCallResponse =
          """
          {"id":"tc-1","object":"chat.completion","created":1,"model":"loop-model",
           "choices":[{"index":0,"message":{"role":"assistant","tool_calls":[
             {"id":"call_1","type":"function","function":{"name":"ping_tool","arguments":"{}"}}
           ]},"finish_reason":"tool_calls"}]}
          """;
      String finalResponse =
          """
          {"id":"final-1","object":"chat.completion","created":1,"model":"loop-model",
           "choices":[{"index":0,"message":{"role":"assistant","content":"Stopped after limit"},"finish_reason":"stop"}]}
          """;
      server.stubFor(
          post(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(containing("Tool call limit"))
              .willReturn(okJson(finalResponse)));
      server.stubFor(
          post(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(notContaining("Tool call limit"))
              .willReturn(okJson(toolCallResponse)));
      var environment =
          new MockEnvironment()
              .withProperty("zalava.model.max-calls-per-tool", "1")
              .withProperty("zalava.model.max-total-tool-calls", "5");
      var store = new ModelProviderStore(root.resolve("bounded-tools"));
      new ModelProviderConfiguration(store, environment::getProperty)
          .save(
              "openai-compatible",
              Map.of(
                  "model",
                  "loop-model",
                  "apiKey",
                  "loop-key",
                  "baseUrl",
                  server.baseUrl() + "/v1"));
      var factory =
          new SpringAiChatClientFactory(
              environment,
              DefaultSessionService.builder()
                  .sessionRepository(InMemorySessionRepository.builder().build())
                  .build(),
              ObservationRegistry.NOOP);
      var candidate = factory.create(ModelProviderConfiguration.runtimeProperties(store.read()));
      try {
        var callback =
            FunctionToolCallback.<Map<String, Object>, String>builder(
                    "ping_tool", (args, ctx) -> "ok")
                .description("Simple test tool")
                .inputType(Map.class)
                .build();
        String answer =
            candidate
                .chatClient()
                .prompt("Keep calling ping_tool")
                .tools(callback)
                .advisors(
                    advisors ->
                        advisors.param(
                            SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, "bounded-loop-test"))
                .call()
                .content();
        assertThat(answer).isEqualTo("Stopped after limit");
      } finally {
        candidate.close().run();
      }
      server.verify(
          1,
          postRequestedFor(urlEqualTo("/v1/chat/completions"))
              .withRequestBody(containing("Tool call limit")));
    } finally {
      server.stop();
    }
  }
}
