package org.zalava.assistant.voice.household.adapter.out.jdbc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Exact;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Field;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ObjectFields;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Rule;
import org.zalava.assistant.voice.household.domain.HouseholdScope.Text;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ToolGrant;
import org.zalava.assistant.voice.household.domain.HouseholdScope.ValueRule;

/** Versioned, closed policy encoding. It never uses Java object deserialization. */
final class HouseholdPolicyCodec {
  private static final int VERSION_1 = 1;
  private static final int VERSION_2 = 2;
  private static final int MAX_BYTES = 131_072;
  private static final int MAX_FIELDS = 256;
  private static final int MAX_DEPTH = 6;
  private static final int MAX_RULES = 128;
  private static final int MAX_STRING = 4096;
  private static final int OBJECT = 1, EXACT = 2, TEXT = 3;
  private static final int STRING = 1, BOOLEAN = 2, NUMBER = 3;

  record Policy(List<Rule> rules, boolean conversational, List<ToolGrant> toolGrants) {
    Policy {
      rules = List.copyOf(rules);
      toolGrants = List.copyOf(toolGrants);
    }
  }

  String encode(List<Rule> rules) {
    return encodePolicy(new Policy(rules, false, List.of()));
  }

  String encodePolicy(Policy policy) {
    List<Rule> rules = policy.rules();
    List<ToolGrant> toolGrants = policy.toolGrants();
    if (rules.size() > MAX_RULES || toolGrants.size() > MAX_RULES) throw invalid();
    boolean extended = policy.conversational() || !toolGrants.isEmpty();
    try {
      var buffer = new ByteArrayOutputStream();
      var out = new DataOutputStream(buffer);
      out.writeInt(extended ? VERSION_2 : VERSION_1);
      out.writeInt(rules.size());
      int[] fields = {0};
      for (Rule rule : rules) {
        string(out, rule.phrase());
        string(out, rule.providerId());
        string(out, rule.generation().toString());
        string(out, rule.operation());
        writeValue(out, rule.arguments(), 0, fields);
      }
      if (extended) {
        out.writeBoolean(policy.conversational());
        out.writeInt(toolGrants.size());
        for (ToolGrant grant : toolGrants) {
          string(out, grant.providerId());
          string(out, grant.generation().toString());
          string(out, grant.operation());
          out.writeBoolean(grant.sideEffecting());
        }
      }
      out.flush();
      if (buffer.size() > MAX_BYTES) throw invalid();
      return Base64.getEncoder().encodeToString(buffer.toByteArray());
    } catch (IOException failure) {
      throw new IllegalStateException("Unable to encode room policy", failure);
    }
  }

  List<Rule> decode(String encoded) {
    return decodePolicy(encoded).rules();
  }

  Policy decodePolicy(String encoded) {
    if (encoded == null || encoded.length() > ((MAX_BYTES + 2) / 3) * 4) throw invalid();
    try {
      byte[] raw = Base64.getDecoder().decode(encoded);
      if (raw.length > MAX_BYTES) throw invalid();
      var in = new DataInputStream(new ByteArrayInputStream(raw));
      int version = in.readInt();
      if (version != VERSION_1 && version != VERSION_2) throw invalid();
      int count = in.readInt();
      if (count < 0 || count > MAX_RULES) throw invalid();
      List<Rule> rules = new ArrayList<>();
      int[] fields = {0};
      for (int i = 0; i < count; i++) {
        String phrase = string(in);
        String provider = string(in);
        UUID generation = UUID.fromString(string(in));
        String operation = string(in);
        ValueRule arguments = readValue(in, 0, fields);
        if (!(arguments instanceof ObjectFields object)) throw invalid();
        rules.add(new Rule(phrase, provider, generation, operation, object));
      }
      boolean conversational = false;
      List<ToolGrant> toolGrants = new ArrayList<>();
      if (version == VERSION_2) {
        conversational = in.readBoolean();
        int grantCount = in.readInt();
        if (grantCount < 0 || grantCount > MAX_RULES) throw invalid();
        for (int i = 0; i < grantCount; i++) {
          String provider = string(in);
          UUID generation = UUID.fromString(string(in));
          String operation = string(in);
          boolean sideEffecting = in.readBoolean();
          toolGrants.add(new ToolGrant(provider, generation, operation, sideEffecting));
        }
      }
      if (in.available() != 0) throw invalid();
      return new Policy(rules, conversational, toolGrants);
    } catch (IOException | IllegalArgumentException failure) {
      throw new IllegalArgumentException("Invalid room policy", failure);
    }
  }

  private void writeValue(DataOutputStream out, ValueRule value, int depth, int[] count)
      throws IOException {
    if (depth > MAX_DEPTH) throw invalid();
    if (value instanceof ObjectFields object) {
      out.writeByte(OBJECT);
      out.writeInt(object.fields().size());
      for (var entry :
          object.fields().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
        if (++count[0] > MAX_FIELDS) throw invalid();
        string(out, entry.getKey());
        out.writeBoolean(entry.getValue().required());
        writeValue(out, entry.getValue().rule(), depth + 1, count);
      }
    } else if (value instanceof Exact exact) {
      out.writeByte(EXACT);
      if (exact.value() instanceof String text) {
        out.writeByte(STRING);
        string(out, text);
      } else if (exact.value() instanceof Boolean bool) {
        out.writeByte(BOOLEAN);
        out.writeBoolean(bool);
      } else if (exact.value() instanceof BigDecimal number) {
        out.writeByte(NUMBER);
        string(out, number.toString());
      } else throw invalid();
    } else if (value instanceof Text text) {
      out.writeByte(TEXT);
      out.writeInt(text.maxCodePoints());
    } else throw invalid();
  }

  private ValueRule readValue(DataInputStream in, int depth, int[] count) throws IOException {
    if (depth > MAX_DEPTH) throw invalid();
    return switch (in.readUnsignedByte()) {
      case OBJECT -> {
        int size = in.readInt();
        if (size < 0 || size > MAX_FIELDS - count[0]) throw invalid();
        Map<String, Field> fields = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
          count[0]++;
          String name = string(in);
          boolean required = in.readBoolean();
          Field previous = fields.put(name, new Field(required, readValue(in, depth + 1, count)));
          if (previous != null) throw invalid();
        }
        yield new ObjectFields(fields);
      }
      case EXACT ->
          switch (in.readUnsignedByte()) {
            case STRING -> new Exact(string(in));
            case BOOLEAN -> new Exact(in.readBoolean());
            case NUMBER -> new Exact(new BigDecimal(string(in)));
            default -> throw invalid();
          };
      case TEXT -> new Text(in.readInt());
      default -> throw invalid();
    };
  }

  private static void string(DataOutputStream out, String value) throws IOException {
    if (value == null || value.length() > MAX_STRING) throw invalid();
    out.writeUTF(value);
  }

  private static String string(DataInputStream in) throws IOException {
    String value = in.readUTF();
    if (value.length() > MAX_STRING) throw invalid();
    return value;
  }

  private static IllegalArgumentException invalid() {
    return new IllegalArgumentException("Invalid room policy");
  }
}
