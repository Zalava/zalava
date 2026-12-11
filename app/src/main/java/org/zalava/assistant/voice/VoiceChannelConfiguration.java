package org.zalava.assistant.voice;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.zalava.assistant.chat.application.port.in.ActorChatCommands;
import org.zalava.assistant.chat.application.port.in.ActorChatQueries;
import org.zalava.assistant.chat.application.port.in.ChatProviderStatus;
import org.zalava.assistant.conversation.application.port.in.ConversationContinuation;
import org.zalava.assistant.voice.application.DefaultVoiceChannelUseCases;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;

@Configuration
public class VoiceChannelConfiguration {

  @Bean
  @ConditionalOnMissingBean
  public VoiceChannelUseCases voiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ObjectProvider<ConversationContinuation> continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceProperties properties) {
    return new DefaultVoiceChannelUseCases(
        runtime,
        chatCommands,
        chatQueries,
        continuation.getIfAvailable(),
        providerStatus,
        accounts,
        properties.toChannelSettings());
  }
}
