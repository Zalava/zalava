package org.zalava.identity.accounts.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.platform.persistence.OptimisticLockConflictException;
import org.zalava.support.ZalavaComponentTest;

@ZalavaComponentTest
class JdbcAccountStoreIntegrationTest {

  @Autowired private AccountStore accounts;

  @Test
  void persistsAndReloadsAnAccountThroughTheFlywayManagedPostgreSqlSchema() {
    Instant createdAt = Instant.parse("2026-08-25T10:15:30Z");
    String login = "integration-member-" + UUID.randomUUID();
    Account account =
        new Account(
            new AccountId(UUID.randomUUID()),
            login,
            "password-hash",
            true,
            AccountRole.MEMBER,
            true,
            createdAt,
            createdAt,
            0);

    accounts.create(account);

    assertThat(accounts.findById(account.id())).contains(account);
    assertThat(accounts.findByLoginName(login)).contains(account);
    assertThat(accounts.findAll()).extracting(Account::loginName).contains(login);
  }

  @Test
  void incrementsVersionAndRejectsAStaleAccountUpdate() {
    Instant now = Instant.parse("2026-08-25T10:15:30Z");
    Account account =
        new Account(
            new AccountId(UUID.randomUUID()),
            "versioned-member-" + UUID.randomUUID(),
            "password-hash",
            true,
            AccountRole.MEMBER,
            true,
            now,
            now,
            0);
    accounts.create(account);

    Account saved = accounts.save(account);

    assertThat(saved.version()).isEqualTo(1);
    assertThat(accounts.findById(account.id())).contains(saved);
    assertThatThrownBy(() -> accounts.save(account))
        .isInstanceOf(OptimisticLockConflictException.class);
  }

  @Test
  void enforcesTheUniqueLoginNameConstraint() {
    Instant now = Instant.parse("2026-08-25T10:15:30Z");
    String login = "unique-member-" + UUID.randomUUID();
    Account first =
        new Account(
            new AccountId(UUID.randomUUID()),
            login,
            "password-hash",
            true,
            AccountRole.MEMBER,
            true,
            now,
            now,
            0);
    Account duplicate =
        new Account(
            new AccountId(UUID.randomUUID()),
            login,
            "password-hash",
            true,
            AccountRole.MEMBER,
            true,
            now,
            now,
            0);
    accounts.create(first);

    assertThatThrownBy(() -> accounts.create(duplicate)).isInstanceOf(DuplicateKeyException.class);
  }
}
