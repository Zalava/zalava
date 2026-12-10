package org.zalava.knowledge.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ConfigurableApplicationContext;
import org.zalava.api.extensions.content.ContentExtractionFailureCategory;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.knowledge.application.KnowledgeLibrary;
import org.zalava.knowledge.application.KnowledgeSourceLifecycle;
import org.zalava.knowledge.application.port.out.KnowledgeDerivationStore;
import org.zalava.knowledge.application.port.out.KnowledgeExtractionRecordStore;
import org.zalava.knowledge.application.port.out.KnowledgeSearchStore;
import org.zalava.knowledge.application.port.out.KnowledgeSourceStore;
import org.zalava.knowledge.domain.DerivationState;
import org.zalava.knowledge.domain.KnowledgeDerivation;
import org.zalava.knowledge.domain.KnowledgeExtractionRecord;
import org.zalava.knowledge.domain.KnowledgeOwnershipDenied;
import org.zalava.knowledge.domain.KnowledgeSource;
import org.zalava.knowledge.domain.KnowledgeSourceId;
import org.zalava.knowledge.domain.KnowledgeVisibility;
import org.zalava.knowledge.domain.SourceProcessingState;
import org.zalava.platform.persistence.OptimisticLockConflictException;
import org.zalava.support.RestartableZalavaApplicationContext;
import org.zalava.support.ZalavaComponentTest;
import org.zalava.support.ZalavaComponentTestInitializer;

@ZalavaComponentTest
class JdbcKnowledgeSourceStoreIntegrationTest {
  @Test
  void cancellationPersistsThroughTheTransactionBoundaryAndRejectsOtherActors() {
    var account =
        accounts.create(
            "cancel-owner-" + UUID.randomUUID(), "OwnerPassword-123", AccountRole.MEMBER);
    var other =
        accounts.create(
            "cancel-other-" + UUID.randomUUID(), "OtherPassword-123", AccountRole.MEMBER);
    var owner = new Actor(account.id());
    var source = lifecycle.register(owner, "cancel.txt", "text/plain", new byte[] {1});
    lifecycle.beginReprocessing(owner, source.id(), "processor", "1");
    assertThatThrownBy(() -> lifecycle.cancelReprocessing(new Actor(other.id()), source.id()))
        .isInstanceOf(KnowledgeOwnershipDenied.class);
    assertThat(sources.findById(source.id()).orElseThrow().processingState())
        .isEqualTo(SourceProcessingState.PROCESSING);
    lifecycle.cancelReprocessing(owner, source.id());
    assertThat(sources.findById(source.id()).orElseThrow().processingState())
        .isEqualTo(SourceProcessingState.CANCELLED);
  }

  @Autowired KnowledgeSourceStore sources;
  @Autowired KnowledgeDerivationStore derivations;
  @Autowired KnowledgeExtractionRecordStore extractionRecords;
  @Autowired KnowledgeSearchStore search;
  @Autowired KnowledgeSourceLifecycle lifecycle;
  @Autowired KnowledgeLibrary library;
  @Autowired AccountLifecycle accounts;

  @Test
  void persistsPrivateSourcesAndOnlyExposesExplicitlySharedSourcesToAnotherMember() {
    var owner =
        accounts.create(
            "knowledge-owner-" + UUID.randomUUID(), "OwnerPassword-123", AccountRole.MEMBER);
    var other =
        accounts.create(
            "knowledge-other-" + UUID.randomUUID(), "OtherPassword-123", AccountRole.MEMBER);
    KnowledgeSource privateSource = source(new Actor(owner.id()), KnowledgeVisibility.PRIVATE);
    KnowledgeSource sharedSource = source(new Actor(owner.id()), KnowledgeVisibility.GROUP_SHARED);

    sources.register(privateSource);
    sources.register(sharedSource);

    assertThat(sources.findById(privateSource.id())).contains(privateSource);
    assertThat(sources.visibleTo(new Actor(other.id())))
        .extracting(KnowledgeSource::id)
        .contains(sharedSource.id())
        .doesNotContain(privateSource.id());
  }

  @Test
  void incrementsVersionAndRejectsAStaleSourceUpdate() {
    var owner =
        accounts.create(
            "versioned-owner-" + UUID.randomUUID(), "OwnerPassword-123", AccountRole.MEMBER);
    KnowledgeSource source = source(new Actor(owner.id()), KnowledgeVisibility.PRIVATE);
    sources.register(source);

    KnowledgeSource saved = sources.save(source.share(Instant.parse("2026-08-27T20:01:00Z")));

    assertThat(saved.version()).isEqualTo(1);
    assertThat(sources.findById(source.id())).contains(saved);
    assertThatThrownBy(() -> sources.save(source.unshare(Instant.parse("2026-08-27T20:02:00Z"))))
        .isInstanceOf(OptimisticLockConflictException.class);
    assertThatThrownBy(() -> sources.delete(source))
        .isInstanceOf(OptimisticLockConflictException.class);
  }

  @Test
  void incrementsPersistenceVersionAndRejectsAStaleDerivationTransition() {
    KnowledgeDerivation candidate =
        new KnowledgeDerivation(
            KnowledgeSourceId.create(),
            1,
            "extractor",
            "1",
            DerivationState.CANDIDATE,
            Instant.parse("2026-08-27T20:00:00Z"),
            0);
    derivations.record(candidate);

    KnowledgeDerivation active =
        derivations.save(
            candidate.withState(DerivationState.ACTIVE, Instant.parse("2026-08-27T20:01:00Z")));

    assertThat(active.persistenceVersion()).isEqualTo(1);
    assertThat(derivations.active(candidate.sourceId())).contains(active);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                derivations.save(
                    candidate.withState(
                        DerivationState.FAILED, Instant.parse("2026-08-27T20:02:00Z"))))
        .isInstanceOf(OptimisticLockConflictException.class);
  }

  @Test
  void persistsBoundedSuccessfulAndTypedFailedExtractionOutcomes() {
    KnowledgeDerivation success =
        new KnowledgeDerivation(
            KnowledgeSourceId.create(),
            1,
            "tika",
            "4.0.0",
            DerivationState.CANDIDATE,
            Instant.now(),
            0);
    KnowledgeDerivation failure =
        new KnowledgeDerivation(
            KnowledgeSourceId.create(),
            1,
            "tika",
            "4.0.0",
            DerivationState.CANDIDATE,
            Instant.now(),
            0);
    derivations.record(success);
    derivations.record(failure);

    extractionRecords.record(KnowledgeExtractionRecord.succeeded(success, "extracted text"));
    extractionRecords.record(
        KnowledgeExtractionRecord.failed(
            failure, ContentExtractionFailureCategory.MALFORMED_INPUT, "Parser rejected input"));

    assertThat(extractionRecords.find(success.sourceId(), success.version()).orElseThrow().text())
        .isEqualTo("extracted text");
    assertThat(
            extractionRecords
                .find(failure.sourceId(), failure.version())
                .orElseThrow()
                .failureCategory())
        .isEqualTo(ContentExtractionFailureCategory.MALFORMED_INPUT);
  }

  @Test
  void findsOnlyActiveDerivationCandidatesThroughThePostgreSqlIndex() {
    var owner =
        accounts.create(
            "postgres-search-owner-" + UUID.randomUUID(), "OwnerPassword-123", AccountRole.MEMBER);
    String token = "renewal-" + UUID.randomUUID().toString().replace("-", "");
    String filename = "source-" + UUID.randomUUID().toString().substring(0, 8) + ".txt";
    KnowledgeSource activeSource =
        source(new Actor(owner.id()), KnowledgeVisibility.PRIVATE, filename);
    KnowledgeSource replacedSource =
        source(new Actor(owner.id()), KnowledgeVisibility.PRIVATE, filename);
    sources.register(activeSource);
    sources.register(replacedSource);
    KnowledgeDerivation active =
        new KnowledgeDerivation(
            activeSource.id(), 1, "tika", "1", DerivationState.CANDIDATE, Instant.now(), 0);
    KnowledgeDerivation replaced =
        new KnowledgeDerivation(
            replacedSource.id(), 1, "tika", "1", DerivationState.CANDIDATE, Instant.now(), 0);
    derivations.record(active);
    derivations.record(replaced);
    KnowledgeDerivation promoted =
        derivations.save(active.withState(DerivationState.ACTIVE, Instant.now()));
    KnowledgeDerivation retired =
        derivations.save(replaced.withState(DerivationState.REPLACED, Instant.now()));
    extractionRecords.record(KnowledgeExtractionRecord.succeeded(promoted, token + " evidence"));
    extractionRecords.record(KnowledgeExtractionRecord.succeeded(retired, token + " evidence"));

    assertThat(
            search.findCandidates(new KnowledgeSearchStore.SearchCriteria(token, null, null, 10)))
        .containsExactly(new KnowledgeSearchStore.Candidate(activeSource.id(), 1));
    assertThat(
            search.findCandidates(
                new KnowledgeSearchStore.SearchCriteria(
                    filename, "text/plain", SourceProcessingState.PENDING, 10)))
        .containsExactly(new KnowledgeSearchStore.Candidate(activeSource.id(), 1));

    lifecycle.hardDelete(new Actor(owner.id()), activeSource.id());

    assertThat(
            search.findCandidates(new KnowledgeSearchStore.SearchCriteria(token, null, null, 10)))
        .isEmpty();
  }

  @Test
  void findsPersistedActiveEvidenceAndRemovesItAfterDeletionFromAFreshApplicationContext() {
    var owner =
        accounts.create(
            "postgres-restart-owner-" + UUID.randomUUID(), "OwnerPassword-123", AccountRole.MEMBER);
    String restartToken = "restart-" + UUID.randomUUID().toString().replace("-", "");
    KnowledgeSource source = source(new Actor(owner.id()), KnowledgeVisibility.PRIVATE);
    sources.register(source);
    KnowledgeDerivation candidate =
        derivations.record(
            new KnowledgeDerivation(
                source.id(), 1, "extractor", "1", DerivationState.CANDIDATE, Instant.now(), 0));
    KnowledgeDerivation active =
        derivations.save(candidate.withState(DerivationState.ACTIVE, Instant.now()));
    extractionRecords.record(
        KnowledgeExtractionRecord.succeeded(active, restartToken + " evidence"));

    try (ConfigurableApplicationContext restarted =
        RestartableZalavaApplicationContext.start(ZalavaComponentTestInitializer.workspacePath())) {
      KnowledgeSearchStore restartedSearch = restarted.getBean(KnowledgeSearchStore.class);
      KnowledgeSourceLifecycle restartedLifecycle =
          restarted.getBean(KnowledgeSourceLifecycle.class);

      assertThat(
              restartedSearch.findCandidates(
                  new KnowledgeSearchStore.SearchCriteria(restartToken, null, null, 10)))
          .containsExactly(new KnowledgeSearchStore.Candidate(source.id(), 1));

      restartedLifecycle.hardDelete(new Actor(owner.id()), source.id());

      assertThat(
              restartedSearch.findCandidates(
                  new KnowledgeSearchStore.SearchCriteria(restartToken, null, null, 10)))
          .isEmpty();
    }
  }

  @Test
  void librarySearchDoesNotLetPrivateNativeCandidatesStarveAnAuthorizedResult() {
    var owner =
        accounts.create(
            "library-owner-" + UUID.randomUUID().toString().substring(0, 8),
            "OwnerPassword-123",
            AccountRole.MEMBER);
    var other =
        accounts.create(
            "library-other-" + UUID.randomUUID().toString().substring(0, 8),
            "OtherPassword-123",
            AccountRole.MEMBER);
    Actor ownerActor = new Actor(owner.id());
    String token = "starvetoken" + UUID.randomUUID().toString().replace("-", "");
    KnowledgeSourceId authorized = active(ownerActor, token + " authorized household note");
    for (int index = 0; index < 25; index++) {
      active(new Actor(other.id()), token + " PRIVATE_CONTENT " + index);
    }

    assertThat(library.search(ownerActor, token, KnowledgeLibrary.MetadataFilter.none(), 1))
        .extracting(KnowledgeLibrary.SourceSummary::id)
        .containsExactly(authorized);
  }

  private KnowledgeSourceId active(Actor owner, String text) {
    Instant created =
        Instant.parse("2026-08-27T20:00:00Z").plusSeconds(ACTIVE_SEQUENCE.incrementAndGet());
    KnowledgeSource source =
        new KnowledgeSource(
            KnowledgeSourceId.create(),
            owner,
            "active-" + UUID.randomUUID().toString().substring(0, 8) + ".txt",
            "text/plain",
            text.length(),
            "a".repeat(64),
            KnowledgeVisibility.PRIVATE,
            SourceProcessingState.PENDING,
            created,
            created,
            0);
    sources.register(source);
    KnowledgeDerivation candidate =
        derivations.record(
            new KnowledgeDerivation(
                source.id(), 1, "fixture", "1", DerivationState.CANDIDATE, created, 0));
    KnowledgeDerivation active =
        derivations.save(candidate.withState(DerivationState.ACTIVE, created));
    extractionRecords.record(KnowledgeExtractionRecord.succeeded(active, text));
    return source.id();
  }

  private static final AtomicLong ACTIVE_SEQUENCE = new AtomicLong();

  private static KnowledgeSource source(Actor owner, KnowledgeVisibility visibility) {
    return source(owner, visibility, "source.txt");
  }

  private static KnowledgeSource source(
      Actor owner, KnowledgeVisibility visibility, String filename) {
    Instant now = Instant.parse("2026-08-27T20:00:00Z");
    return new KnowledgeSource(
        KnowledgeSourceId.create(),
        owner,
        filename,
        "text/plain",
        7,
        "a".repeat(64),
        visibility,
        SourceProcessingState.PENDING,
        now,
        now,
        0);
  }
}
