package org.zalava.capabilities.management.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ConfigurationField;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;

/**
 * Pure-Java projection of a module's JSON Schema configuration descriptor and snapshot into
 * bounded, secret-masked read-only fields.
 */
public final class ConfigurationSchemaProjection {

  public static final String REDACTED = "[REDACTED]";
  static final int MAX_FIELDS = 50;
  static final int MAX_DEPTH = 4;
  private static final int MAX_VALUE_LENGTH = 160;
  private static final Set<String> SENSITIVE_TOKENS =
      Set.of("secret", "password", "token", "apikey", "api_key", "credential", "privatekey");

  private ConfigurationSchemaProjection() {}

  public static List<ConfigurationField> fields(
      ModuleConfigurationDescriptor descriptor, ModuleConfigurationSnapshot snapshot) {
    if (descriptor == null) return List.of();
    Map<String, Object> values = snapshot == null ? Map.of() : snapshot.factories();
    Map<String, String> secretRefs = snapshot == null ? Map.of() : snapshot.secretReferences();
    List<ConfigurationField> result = new ArrayList<>();
    walk(result, "", descriptor.jsonSchema(), values, secretRefs, 0);
    return List.copyOf(result);
  }

  public static List<String> requiredFieldPaths(ModuleConfigurationDescriptor descriptor) {
    return fields(descriptor, null).stream()
        .filter(ConfigurationField::required)
        .map(ConfigurationField::path)
        .toList();
  }

  public static boolean hasProperties(ModuleConfigurationDescriptor descriptor) {
    if (descriptor == null) return false;
    return !map(descriptor.jsonSchema().get("properties")).isEmpty();
  }

  private static void walk(
      List<ConfigurationField> fields,
      String prefix,
      Map<String, Object> schema,
      Map<String, Object> values,
      Map<String, String> secretRefs,
      int depth) {
    if (depth > MAX_DEPTH || fields.size() >= MAX_FIELDS) return;
    Map<String, Object> properties = map(schema.get("properties"));
    List<String> required = strings(schema.get("required"));
    for (Map.Entry<String, Object> entry : properties.entrySet()) {
      if (fields.size() >= MAX_FIELDS) break;
      String name = entry.getKey();
      Map<String, Object> property = map(entry.getValue());
      String path = prefix.isEmpty() ? name : prefix + "." + name;
      Object rawValue = values.get(name);
      if (("object".equals(property.get("type")) || property.containsKey("properties"))
          && depth < MAX_DEPTH) {
        walk(fields, path, property, map(rawValue), secretRefs, depth + 1);
        continue;
      }
      boolean secret = isSecret(name, path, property, secretRefs);
      boolean configured =
          rawValue != null && !String.valueOf(rawValue).isBlank()
              || (secretRefs.containsKey(path) && !secretRefs.get(path).isBlank())
              || (secretRefs.containsKey(name) && !secretRefs.get(name).isBlank());
      String displayValue = secret ? (configured ? REDACTED : "") : formatValue(rawValue);
      fields.add(
          new ConfigurationField(
              text(path),
              text(string(property.get("title"), path)),
              text(string(property.get("type"), "string")),
              required.contains(name),
              secret,
              configured,
              displayValue,
              text(string(property.get("description"), ""))));
    }
  }

  private static boolean isSecret(
      String name, String path, Map<String, Object> schema, Map<String, String> secretRefs) {
    if (name.endsWith("Ref")
        || Boolean.TRUE.equals(schema.get("x-secret-reference"))
        || Boolean.TRUE.equals(schema.get("writeOnly"))
        || "password".equalsIgnoreCase(string(schema.get("format"), ""))
        || secretRefs.containsKey(path)
        || secretRefs.containsKey(name)) {
      return true;
    }
    String normalized = name.toLowerCase(Locale.ROOT).replace("-", "_");
    for (String token : SENSITIVE_TOKENS) {
      if (normalized.contains(token)) return true;
    }
    return false;
  }

  private static String formatValue(Object value) {
    if (value == null) return "";
    String text = text(String.valueOf(value));
    if (text.length() <= MAX_VALUE_LENGTH) return text;
    return text.substring(0, MAX_VALUE_LENGTH - 1) + "…";
  }

  private static String text(String value) {
    if (value == null) return "";
    StringBuilder cleaned = new StringBuilder(Math.min(value.length(), 240));
    for (int i = 0; i < value.length() && cleaned.length() < 240; i++) {
      char ch = value.charAt(i);
      if (!Character.isISOControl(ch)) cleaned.append(ch);
    }
    return cleaned.toString().trim();
  }

  private static String string(Object value, String fallback) {
    return value instanceof String s && !s.isBlank() ? s : fallback;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return value instanceof Map<?, ?> raw ? (Map<String, Object>) raw : Map.of();
  }

  private static List<String> strings(Object value) {
    if (!(value instanceof List<?> list)) return List.of();
    return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
  }
}
