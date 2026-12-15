package org.zalava.modules.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.zalava.api.FactorySecretAccess;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.install.application.port.out.ModuleEnablement.EnabledModule;
import org.zalava.modules.catalog.install.application.port.out.ModuleEnablement.RuntimeArtifact;

class ProviderBindingTest {
  private static EnabledModule module(String runtimeDigest) {
    return new EnabledModule(
        "example",
        "1",
        "example.jar",
        "sha256:" + "a".repeat(64),
        "*",
        null,
        null,
        null,
        List.of(),
        List.of(new RuntimeArtifact("lib.jar", runtimeDigest)));
  }

  private static ModuleConfigurationSnapshot config(Object setting) {
    return new ModuleConfigurationSnapshot(
        "example", "1", "schema", Map.of("options", setting), Map.of("credential", "key"));
  }

  @Test
  void bindsRuntimeDependenciesTypedSettingsAndResolvedSecrets() {
    var installed = module("sha256:" + "b".repeat(64));
    var settings = config(List.of(true, 1, "1"));
    char[] buffer = "original".toCharArray();
    var pin = ProviderBinding.compute(installed, settings, ref -> Optional.of(buffer));
    assertThat(pin).isPresent();
    assertThat(buffer).containsOnly((char) 0);
    FactorySecretAccess original = ref -> Optional.of("original".toCharArray());
    assertThat(ProviderBinding.compute(installed, settings, original)).isEqualTo(pin);
    assertThat(
            ProviderBinding.compute(
                installed, settings, ref -> Optional.of("rotated".toCharArray())))
        .isPresent()
        .isNotEqualTo(pin);
    assertThat(ProviderBinding.compute(installed, config(List.of(true, "1", 1)), original))
        .isPresent()
        .isNotEqualTo(pin);
    assertThat(ProviderBinding.compute(module("sha256:" + "c".repeat(64)), settings, original))
        .isPresent()
        .isNotEqualTo(pin);
    assertThat(ProviderBinding.compute(module("unverified"), settings, original)).isEmpty();
    assertThat(ProviderBinding.compute(installed, settings, FactorySecretAccess.none())).isEmpty();
    assertThat(ProviderBinding.compute(installed, config(new Object()), original)).isEmpty();
  }
}
