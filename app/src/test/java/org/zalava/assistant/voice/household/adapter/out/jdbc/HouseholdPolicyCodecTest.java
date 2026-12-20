package org.zalava.assistant.voice.household.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.zalava.assistant.voice.household.adapter.out.jdbc.HouseholdPolicyCodec.Policy;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;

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

  @Test
  void roundTripsVersion2PoliciesWithConversationAndToolGrants() {
    var rule =
        new Rule(
            "enciende la luz",
            "provider",
            UUID.randomUUID(),
            "action",
            new ObjectFields(Map.of("target", new Field(true, new Exact("light.room")))));
    var readGrant = new ToolGrant("items", UUID.randomUUID(), "list_items", false);
    var writeGrant = new ToolGrant("items", UUID.randomUUID(), "add_item", true);
    var policy = new Policy(List.of(rule), true, List.of(readGrant, writeGrant));
    String encoded = codec.encodePolicy(policy);
    assertThat(codec.decodePolicy(encoded)).isEqualTo(policy);
    assertThat(codec.decode(encoded)).containsExactly(rule);

    var grantsOnly = new Policy(List.of(), false, List.of(readGrant));
    assertThat(codec.decodePolicy(codec.encodePolicy(grantsOnly))).isEqualTo(grantsOnly);

    byte[] raw = Base64.getDecoder().decode(encoded);
    raw[3] = 3;
    assertThatIllegalArgumentException()
        .isThrownBy(() -> codec.decodePolicy(Base64.getEncoder().encodeToString(raw)));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                codec.decodePolicy(
                    Base64.getEncoder().encodeToString(Arrays.copyOf(raw, raw.length - 1))));
    var tooMany = new Policy(List.of(), false, Collections.nCopies(129, readGrant));
    assertThatIllegalArgumentException().isThrownBy(() -> codec.encodePolicy(tooMany));
    assertThatIllegalArgumentException().isThrownBy(() -> codec.decodePolicy(null));
  }
}
