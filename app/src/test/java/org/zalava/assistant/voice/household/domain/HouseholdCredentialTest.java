package org.zalava.assistant.voice.household.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.security.SecureRandom;
import org.junit.jupiter.api.Test;

class HouseholdCredentialTest {
  @Test
  void issuedCredentialVerifiesOnlyItsCanonicalSecretAndDoesNotExposeItInLogs() {
    var issued = HouseholdCredential.issue(new SecureRandom());
    var other = HouseholdCredential.issue(new SecureRandom());
    assertThat(issued.token()).hasSize(43).isNotEqualTo(other.token());
    assertThat(issued.verifier().verifies(issued.token())).isTrue();
    assertThat(issued.verifier().verifies(other.token())).isFalse();
    assertThat(issued.verifier().verifies(issued.token() + "=")).isFalse();
    assertThat(issued.verifier().verifies("?".repeat(43))).isFalse();
    assertThat(issued.verifier().verifies(null)).isFalse();
    assertThat(issued.toString()).doesNotContain(issued.token());
  }

  @Test
  void storedDigestIsDefensivelyCopied() {
    var issued = HouseholdCredential.issue(new SecureRandom());
    byte[] digest = issued.verifier().digest();
    var restored = HouseholdCredential.fromDigest(digest);
    digest[0] ^= 1;
    byte[] exported = restored.digest();
    exported[0] ^= 1;
    assertThat(restored.verifies(issued.token())).isTrue();
    assertThatIllegalArgumentException()
        .isThrownBy(() -> HouseholdCredential.fromDigest(new byte[1]));
  }
}
