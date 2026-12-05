package org.zalava.capabilities.management.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ConfigurationField;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;

class ConfigurationSchemaProjectionTest {

  @Test
  void masksSecretFieldsAndPreservesNonSecretStatus() {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put(
        "endpoint", Map.of("type", "string", "title", "Endpoint URL", "description", "Base URL"));
    properties.put(
        "apiTokenRef",
        Map.of("type", "string", "title", "API Token", "x-secret-reference", Boolean.TRUE));
    properties.put(
        "webhookPassword", Map.of("type", "string", "format", "password", "writeOnly", true));
    properties.put("emptySecretRef", Map.of("type", "string"));
    properties.put(
        "nested",
        Map.of(
            "type",
            "object",
            "properties",
            Map.of(
                "clientSecret", Map.of("type", "string"),
                "retries", Map.of("type", "integer"))));

    ModuleConfigurationDescriptor descriptor =
        new ModuleConfigurationDescriptor(
            Map.of(
                "$id",
                "urn:test:config:v1",
                "type",
                "object",
                "properties",
                properties,
                "required",
                List.of("endpoint")));

    ModuleConfigurationSnapshot snapshot =
        new ModuleConfigurationSnapshot(
            "mod-a",
            "1.0.0",
            "urn:test:config:v1",
            Map.of(
                "endpoint", "https://example.invalid/\u0007api",
                "webhookPassword", "raw-password-should-never-leak",
                "nested", Map.of("clientSecret", "raw-client-secret", "retries", 3)),
            Map.of("apiTokenRef", "secret-store-handle-123"));

    assertThat(ConfigurationSchemaProjection.hasProperties(descriptor)).isTrue();
    assertThat(ConfigurationSchemaProjection.requiredFieldPaths(descriptor))
        .containsExactly("endpoint");

    List<ConfigurationField> fields = ConfigurationSchemaProjection.fields(descriptor, snapshot);
    assertThat(fields).hasSize(6);

    ConfigurationField endpoint = field(fields, "endpoint");
    assertThat(endpoint.required()).isTrue();
    assertThat(endpoint.secret()).isFalse();
    assertThat(endpoint.configured()).isTrue();
    assertThat(endpoint.value()).isEqualTo("https://example.invalid/api");

    ConfigurationField apiTokenRef = field(fields, "apiTokenRef");
    assertThat(apiTokenRef.secret()).isTrue();
    assertThat(apiTokenRef.configured()).isTrue();
    assertThat(apiTokenRef.value()).isEqualTo(ConfigurationSchemaProjection.REDACTED);

    ConfigurationField webhookPassword = field(fields, "webhookPassword");
    assertThat(webhookPassword.secret()).isTrue();
    assertThat(webhookPassword.configured()).isTrue();
    assertThat(webhookPassword.value()).isEqualTo(ConfigurationSchemaProjection.REDACTED);

    ConfigurationField emptySecretRef = field(fields, "emptySecretRef");
    assertThat(emptySecretRef.secret()).isTrue();
    assertThat(emptySecretRef.configured()).isFalse();
    assertThat(emptySecretRef.value()).isEmpty();

    ConfigurationField clientSecret = field(fields, "nested.clientSecret");
    assertThat(clientSecret.secret()).isTrue();
    assertThat(clientSecret.configured()).isTrue();
    assertThat(clientSecret.value()).isEqualTo(ConfigurationSchemaProjection.REDACTED);

    ConfigurationField retries = field(fields, "nested.retries");
    assertThat(retries.secret()).isFalse();
    assertThat(retries.configured()).isTrue();
    assertThat(retries.value()).isEqualTo("3");
  }

  @Test
  void handlesNullDescriptorEmptyPropertiesLongValuesAndFieldCaps() {
    assertThat(ConfigurationSchemaProjection.hasProperties(null)).isFalse();
    assertThat(ConfigurationSchemaProjection.fields(null, null)).isEmpty();
    assertThat(ConfigurationSchemaProjection.requiredFieldPaths(null)).isEmpty();

    Map<String, Object> many = new LinkedHashMap<>();
    for (int i = 0; i < 60; i++) {
      many.put("field" + i, Map.of("type", "string"));
    }
    ModuleConfigurationDescriptor descriptor =
        new ModuleConfigurationDescriptor(Map.of("type", "object", "properties", many));
    ModuleConfigurationSnapshot snapshot =
        new ModuleConfigurationSnapshot(
            "mod-many", "1.0.0", "urn:test:many:v1", Map.of("field0", "x".repeat(220)), Map.of());

    List<ConfigurationField> fields = ConfigurationSchemaProjection.fields(descriptor, snapshot);
    assertThat(fields).hasSize(ConfigurationSchemaProjection.MAX_FIELDS);
    assertThat(fields.getFirst().value()).hasSize(160).endsWith("…");
  }

  private static ConfigurationField field(List<ConfigurationField> fields, String path) {
    return fields.stream().filter(f -> f.path().equals(path)).findFirst().orElseThrow();
  }
}
