package org.zalava.assistant.voice.household.application.port.out;

import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.application.HouseholdVoice;
import org.zalava.assistant.voice.household.domain.HouseholdScope;

/** Isolated conversational model port for restricted shared-room voice turns. */
public interface HouseholdConversation {
  boolean ready();

  String reply(Request request);

  record Request(
      RoomPrincipal principal,
      HouseholdScope scope,
      String transcript,
      HouseholdVoice.Language language) {}
}
