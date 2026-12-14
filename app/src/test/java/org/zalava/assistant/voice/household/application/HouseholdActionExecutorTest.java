package org.zalava.assistant.voice.household.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.Outcome;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor.Request;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Status;

class HouseholdActionExecutorTest {
  private final UUID generation = UUID.randomUUID();
  private final AtomicInteger invocations = new AtomicInteger();
  private final AtomicInteger releases = new AtomicInteger();
  private final HouseholdScope active =
      new HouseholdScope(
          "room",
          7,
          Status.ACTIVE,
          List.of(
              new Rule(
                  "enciende la luz",
                  "provider",
                  generation,
                  "turn_on",
                  new ObjectFields(
                      Map.of("target", new Field(true, new Exact("light.living_room")))))));

  @Test
  void checksScopeAndProviderGenerationBeforeDispatchAndReleasesScope() {
    var executor = executor(active, generation, true);
    assertThat(executor.execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.EXECUTED);
    assertThat(invocations).hasValue(1);
    assertThat(releases).hasValue(1);
  }

  @Test
  void deniesRevokedStaleWrongGenerationAndUnexpectedArguments() {
    assertThat(
            executor(
                    new HouseholdScope("room", 7, Status.REVOKED, active.rules()), generation, true)
                .execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.DENIED);
    assertThat(
            executor(active, generation, true)
                .execute(request(6, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.DENIED);
    assertThat(
            executor(active, UUID.randomUUID(), true)
                .execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.DENIED);
    assertThat(
            executor(active, generation, true)
                .execute(request(7, Map.of("target", "light.living_room", "override", true))))
        .isEqualTo(Outcome.DENIED);
    assertThat(invocations).hasValue(0);
  }

  @Test
  void unknownScopeInvalidArgumentsAndProviderFailureDoNotExecuteOrExposeData() {
    var missing =
        new HouseholdActionExecutor(
            room -> Optional.empty(),
            (principal, provider, op, args, authorized) -> Outcome.DENIED);
    assertThat(missing.execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.DENIED);
    var mutable = new HashMap<String, Object>();
    mutable.put("target", List.of("light.living_room"));
    assertThat(executor(active, generation, true).execute(request(7, mutable)))
        .isEqualTo(Outcome.DENIED);
    assertThat(
            executor(active, generation, false)
                .execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.FAILED);
  }

  @Test
  void reportsUnknownWhenDispatchThrowsAndNeverAutomaticallyRetries() {
    var executor =
        new HouseholdActionExecutor(
            room ->
                Optional.of(
                    new HouseholdActionExecutor.ScopeLease() {
                      public HouseholdScope value() {
                        return active;
                      }

                      public void close() {}
                    }),
            (principal, provider, op, args, authorized) -> {
              invocations.incrementAndGet();
              throw new IllegalStateException("possibly executed");
            });
    assertThat(executor.execute(request(7, Map.of("target", "light.living_room"))))
        .isEqualTo(Outcome.UNKNOWN);
    assertThat(invocations).hasValue(1);
  }

  @Test
  void rejectsInvalidArgumentsAndMalformedRequestsBeforeCallingTheProvider() {
    var executor = executor(active, generation, true);
    var principal = request(7, Map.of()).principal();
    assertThat(executor.execute(null)).isEqualTo(Outcome.DENIED);
    assertThat(executor.execute(new Request(null, "provider", "turn_on", Map.of())))
        .isEqualTo(Outcome.DENIED);
    assertThat(executor.execute(new Request(principal, null, "turn_on", Map.of())))
        .isEqualTo(Outcome.DENIED);
    assertThat(executor.execute(new Request(principal, "provider", null, Map.of())))
        .isEqualTo(Outcome.DENIED);
    assertThat(executor.execute(request(7, null))).isEqualTo(Outcome.DENIED);
    var cyclic = new HashMap<String, Object>();
    cyclic.put("target", cyclic);
    assertThat(executor.execute(request(7, cyclic))).isEqualTo(Outcome.DENIED);
    var large = new HashMap<String, Object>();
    for (int i = 0; i < 257; i++) large.put("x" + i, i);
    assertThat(executor.execute(request(7, large))).isEqualTo(Outcome.DENIED);
    assertThat(executor.execute(request(7, Map.of("x".repeat(4097), true))))
        .isEqualTo(Outcome.DENIED);
    for (Object invalid :
        List.of(
            "x".repeat(4097),
            Double.NaN,
            Float.NEGATIVE_INFINITY,
            Map.of(12, "lamp"),
            true,
            (byte) 1,
            (short) 2,
            3,
            4L,
            5.0,
            6.0f,
            BigDecimal.ONE,
            BigInteger.ONE)) {
      assertThat(executor.execute(request(7, Map.of("target", invalid)))).isEqualTo(Outcome.DENIED);
    }
    assertThat(invocations).hasValue(0);
  }

  private Request request(long revision, Map<String, ?> args) {
    var issued = HouseholdCredential.issue(new SecureRandom());
    var scope = new HouseholdScope("room", revision, Status.ACTIVE, List.of());
    var authenticator =
        new HouseholdAuthenticator(
            room ->
                Optional.of(
                    new HouseholdAuthenticator.CredentialLease() {
                      public HouseholdScope scope() {
                        return scope;
                      }

                      public HouseholdCredential credential() {
                        return issued.verifier();
                      }

                      public void close() {}
                    }));
    return new Request(
        authenticator.authenticate("room", issued.token()).orElseThrow(),
        "provider",
        "turn_on",
        args);
  }

  private HouseholdActionExecutor executor(
      HouseholdScope scope, UUID currentGeneration, boolean success) {
    return new HouseholdActionExecutor(
        room ->
            Optional.of(
                new HouseholdActionExecutor.ScopeLease() {
                  public HouseholdScope value() {
                    return scope;
                  }

                  public void close() {
                    releases.incrementAndGet();
                  }
                }),
        (principal, provider, operation, args, authorized) -> {
          if (!authorized.test(currentGeneration)) return Outcome.DENIED;
          invocations.incrementAndGet();
          return success ? Outcome.EXECUTED : Outcome.FAILED;
        });
  }
}
