package org.zalava.assistant.voice.household.application;

import java.util.Objects;
import java.util.Optional;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;

/** Resolves a room credential into a short-lived principal without borrowing account authority. */
public final class HouseholdAuthenticator {
  private final CredentialLeases credentials;

  public HouseholdAuthenticator(CredentialLeases credentials) {
    this.credentials = Objects.requireNonNull(credentials);
  }

  public Optional<RoomPrincipal> authenticate(String roomId, String token) {
    if (roomId == null || token == null) return Optional.empty();
    try (CredentialLease lease = credentials.acquire(roomId).orElse(null)) {
      if (lease == null || lease.scope() == null || lease.credential() == null)
        return Optional.empty();
      var scope = lease.scope();
      if (!roomId.equals(scope.roomId())
          || !lease.credential().verifies(token)
          || scope.status() != HouseholdScope.Status.ACTIVE) return Optional.empty();
      return Optional.of(new RoomPrincipal(scope.roomId(), scope.revision()));
    }
  }

  /** Scope and verifier must be read atomically under a lease coordinated with revocation. */
  public interface CredentialLeases {
    Optional<CredentialLease> acquire(String roomId);
  }

  public interface CredentialLease extends AutoCloseable {
    HouseholdScope scope();

    HouseholdCredential credential();

    @Override
    void close();
  }

  /** Opaque, server-created room identity, bound to the authenticated policy revision. */
  public static final class RoomPrincipal {
    private final String roomId;
    private final long revision;

    private RoomPrincipal(String roomId, long revision) {
      this.roomId = roomId;
      this.revision = revision;
    }

    public String roomId() {
      return roomId;
    }

    public long revision() {
      return revision;
    }
  }
}
