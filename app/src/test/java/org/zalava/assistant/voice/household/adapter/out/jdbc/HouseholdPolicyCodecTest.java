package org.zalava.assistant.voice.household.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;

class HouseholdPolicyCodecTest {
  private final HouseholdPolicyCodec codec = new HouseholdPolicyCodec();

  @Test
  void roundTripsTypedClosedRules() {
    var rule =
        new Rule(
            "enciende la luz",
            "provider",
            UUID.randomUUID(),
            "action",
            new ObjectFields(
                Map.of(
                    "target", new Field(true, new Exact("light.room")),
                    "name", new Field(false, new Text(32)),
                    "details",
                        new Field(
                            false,
                            new ObjectFields(
                                Map.of(
                                    "level", new Field(true, new Exact(25)),
                                    "active", new Field(true, new Exact(true))))))));
    assertThat(codec.decode(codec.encode(List.of(rule)))).containsExactly(rule);
    assertThat(codec.encode(List.of(rule))).isEqualTo(codec.encode(List.of(rule)));
  }

  @Test
  void rejectsInvalidVersionsTruncationTrailingDataAndOversizedDocuments() {
    String valid = codec.encode(List.of());
    byte[] bytes = Base64.getDecoder().decode(valid);
    bytes[3] = 2;
    assertThatIllegalArgumentException()
        .isThrownBy(() -> codec.decode(Base64.getEncoder().encodeToString(bytes)));
    assertThatIllegalArgumentException().isThrownBy(() -> codec.decode("@@@"));
    assertThatIllegalArgumentException().isThrownBy(() -> codec.decode("A".repeat(200_000)));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> codec.decode(Base64.getEncoder().encodeToString(new byte[] {0, 0, 0, 1})));
    byte[] trailing = Arrays.copyOf(Base64.getDecoder().decode(valid), 9);
    assertThatIllegalArgumentException()
        .isThrownBy(() -> codec.decode(Base64.getEncoder().encodeToString(trailing)));
  }
}
