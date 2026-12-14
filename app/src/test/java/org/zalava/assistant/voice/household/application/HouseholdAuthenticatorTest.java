package org.zalava.assistant.voice.household.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;

class HouseholdAuthenticatorTest {
  private final HouseholdCredential.Issued issued = HouseholdCredential.issue(new SecureRandom());
  private final AtomicInteger closed = new AtomicInteger();

  @Test
  void authenticatesOnlyTheBoundActiveRoomAndReturnsNoAccountPrincipal() {
    var auth = authenticator(new HouseholdScope("room", 4, Status.ACTIVE, List.of()));
    var principal = auth.authenticate("room", issued.token()).orElseThrow();
    assertThat(principal.roomId()).isEqualTo("room");
    assertThat(principal.revision()).isEqualTo(4);
    assertThat(auth.authenticate("room", "incorrect")).isEmpty();
    assertThat(auth.authenticate("another-room", issued.token())).isEmpty();
    assertThat(closed).hasValue(3);
  }

  @Test
  void rejectsUnknownOrRevokedRooms() {
    var unknown = new HouseholdAuthenticator(room -> Optional.empty());
    assertThat(unknown.authenticate("room", issued.token())).isEmpty();
    var revoked = authenticator(new HouseholdScope("room", 5, Status.REVOKED, List.of()));
    assertThat(revoked.authenticate("room", issued.token())).isEmpty();
    assertThat(revoked.authenticate(null, issued.token())).isEmpty();
  }

  private HouseholdAuthenticator authenticator(HouseholdScope scope) {
    return new HouseholdAuthenticator(
        room ->
            Optional.of(
                new HouseholdAuthenticator.CredentialLease() {
                  public HouseholdScope scope() {
                    return scope;
                  }

                  public HouseholdCredential credential() {
                    return issued.verifier();
                  }

                  public void close() {
                    closed.incrementAndGet();
                  }
                }));
  }
}
