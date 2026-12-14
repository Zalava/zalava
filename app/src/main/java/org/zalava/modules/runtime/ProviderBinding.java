package org.zalava.modules.runtime;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.zalava.api.FactorySecretAccess;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.install.application.port.out.ModuleEnablement.EnabledModule;

/** Stable identifier for a verified artifact bundle and the configuration used to build it. */
final class ProviderBinding {
  private static final System.Logger LOG = System.getLogger(ProviderBinding.class.getName());
  private final MessageDigest digest;

  private ProviderBinding() throws NoSuchAlgorithmException {
    digest = MessageDigest.getInstance("SHA-256");
  }

  static Optional<UUID> compute(
      EnabledModule module, ModuleConfigurationSnapshot snapshot, FactorySecretAccess secrets) {
    try {
      var pin = new ProviderBinding();
      pin.value("zalava-provider-binding-v1");
      pin.value(module.moduleId());
      pin.value(module.version());
      pin.artifact(module.artifactDigest());
      pin.length(module.runtimeArtifacts().size());
      for (var artifact : module.runtimeArtifacts()) pin.artifact(artifact.artifactDigest());
      if (snapshot != null) {
        pin.value(snapshot.schemaId());
        pin.value(snapshot.factories());
        pin.value(snapshot.secretReferences());
        for (String reference : new TreeMap<>(snapshot.secretReferences()).values()) {
          char[] secret = secrets.resolve(reference).orElseThrow();
          try {
            var bytes = StandardCharsets.UTF_8.encode(CharBuffer.wrap(secret));
            pin.length(bytes.remaining());
            pin.digest.update(bytes);
            Arrays.fill(bytes.array(), (byte) 0);
          } finally {
            Arrays.fill(secret, (char) 0);
          }
        }
      }
      var result = ByteBuffer.wrap(pin.digest.digest());
      return Optional.of(new UUID(result.getLong(), result.getLong()));
    } catch (RuntimeException | NoSuchAlgorithmException unavailable) {
      // Unverifiable configurations are ineligible for persistent grants.
      LOG.log(
          System.Logger.Level.WARNING,
          "Cannot bind module {0}: {1}",
          module.moduleId(),
          unavailable.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private void artifact(String digest) {
    if (!digest.matches("sha256:[0-9a-f]{64}")) throw new IllegalArgumentException();
    value(digest);
  }

  private void length(int size) {
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(size).array());
  }

  private void value(Object value) {
    if (value instanceof Map<?, ?> map) {
      digest.update((byte) 1);
      length(map.size());
      var sorted = new TreeMap<String, Object>();
      map.forEach((key, item) -> sorted.put((String) key, item));
      sorted.forEach(
          (key, item) -> {
            value(key);
            value(item);
          });
    } else if (value instanceof List<?> list) {
      digest.update((byte) 2);
      length(list.size());
      list.forEach(this::value);
    } else if (value instanceof String || value instanceof Number || value instanceof Boolean) {
      digest.update((byte) 3);
      byte[] data = (value.getClass().getName() + "=" + value).getBytes(StandardCharsets.UTF_8);
      length(data.length);
      digest.update(data);
    } else throw new IllegalArgumentException();
  }
}
