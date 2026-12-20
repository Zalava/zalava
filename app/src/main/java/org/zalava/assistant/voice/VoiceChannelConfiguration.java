package org.zalava.assistant.voice;

import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.zalava.assistant.agent.WorkspaceLanguageSettings;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.assistant.chat.application.port.in.ActorChatCommands;
import org.zalava.assistant.chat.application.port.in.ActorChatQueries;
import org.zalava.assistant.chat.application.port.in.ChatProviderStatus;
import org.zalava.assistant.conversation.application.port.in.ConversationContinuation;
import org.zalava.assistant.models.configuration.application.port.in.ModelGenerationSource;
import org.zalava.assistant.voice.application.DefaultVoiceChannelUseCases;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases;
import org.zalava.assistant.voice.household.adapter.out.jdbc.JdbcHouseholdRoomStore;
import org.zalava.assistant.voice.household.adapter.out.runtime.RuntimeHouseholdOperations;
import org.zalava.assistant.voice.household.adapter.out.springai.SpringAiHouseholdConversation;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator;
import org.zalava.assistant.voice.household.application.HouseholdVoice;
import org.zalava.assistant.voice.household.application.RoomProvisioning;
import org.zalava.assistant.voice.household.application.RoomTurnWindow;
import org.zalava.assistant.voice.household.application.port.out.HouseholdConversation;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.platform.observability.application.port.out.OperationalMetrics;

@Configuration
public class VoiceChannelConfiguration {

  @Bean
  public JdbcHouseholdRoomStore householdRoomStore(DataSource dataSource) {
    return new JdbcHouseholdRoomStore(dataSource);
  }

  @Bean
  public HouseholdActionExecutor householdActions(
      JdbcHouseholdRoomStore rooms, RuntimeQueries runtime) {
    return new HouseholdActionExecutor(rooms.scopes(), new RuntimeHouseholdOperations(runtime));
  }

  @Bean
  public RoomProvisioning roomProvisioning(
      AccountStore accounts,
      JdbcHouseholdRoomStore rooms,
      RuntimeQueries runtime,
      VoiceProperties properties) {
    return new RoomProvisioning(accounts, rooms, runtime, properties.getRoomCommands());
  }

  public HouseholdVoice householdVoice(
      RoomProvisioning provisioning,
      HouseholdAuthenticator auth,
      JdbcHouseholdRoomStore rooms,
      HouseholdActionExecutor actions,
      RuntimeQueries runtime,
      VoiceProperties properties) {
    return new HouseholdVoice(
        provisioning,
        auth,
        rooms.scopes(),
        actions,
        runtime,
        properties.toChannelSettings(),
        properties.getRoomLanguage());
  }

  @Bean
  public RoomTurnWindow roomTurnWindow() {
    return new RoomTurnWindow();
  }

  @Bean
  public HouseholdConversation householdConversation(
      ModelGenerationSource<ChatClient> generations,
      ChatProviderStatus providerStatus,
      RuntimeQueries runtime,
      HouseholdActionExecutor actions,
      ModelBoundary modelBoundary,
      VoiceProperties properties,
      RoomTurnWindow turnWindow) {
    return new SpringAiHouseholdConversation(
        generations,
        providerStatus,
        runtime,
        actions,
        modelBoundary,
        properties.toChannelSettings(),
        turnWindow);
  }

  @Bean
  public HouseholdVoice householdVoice(
      RoomProvisioning provisioning,
      HouseholdAuthenticator auth,
      JdbcHouseholdRoomStore rooms,
      HouseholdActionExecutor actions,
      RuntimeQueries runtime,
      VoiceProperties properties,
      Environment environment,
      WorkspaceLanguageSettings languageSettings,
      HouseholdConversation conversation,
      RoomTurnWindow turnWindow) {
    Supplier<HouseholdVoice.Language> language =
        () ->
            environment.containsProperty("agent.voice.room-language")
                ? properties.getRoomLanguage()
                : (languageSettings.current().startsWith("es")
                    ? HouseholdVoice.Language.ES
                    : HouseholdVoice.Language.EN);
    return new HouseholdVoice(
        provisioning,
        auth,
        rooms.scopes(),
        actions,
        runtime,
        properties.toChannelSettings(),
        language,
        conversation,
        turnWindow);
  }

  @Bean
  public HouseholdAuthenticator householdAuthenticator(JdbcHouseholdRoomStore rooms) {
    return new HouseholdAuthenticator(rooms.credentials());
  }

  @Bean
  @ConditionalOnMissingBean
  public VoiceChannelUseCases voiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ObjectProvider<ConversationContinuation> continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceProperties properties,
      ModelBoundary modelBoundary,
      ObjectProvider<OperationalMetrics> metrics,
      WorkspaceLanguageSettings languageSettings) {
    return new DefaultVoiceChannelUseCases(
        runtime,
        chatCommands,
        chatQueries,
        continuation.getIfAvailable(),
        providerStatus,
        accounts,
        properties.toChannelSettings(),
        modelBoundary::redact,
        metrics.getIfAvailable(() -> OperationalMetrics.NOOP),
        languageSettings::current);
  }
}
