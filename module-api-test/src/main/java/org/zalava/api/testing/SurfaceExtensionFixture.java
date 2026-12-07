package org.zalava.api.testing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;

/**
 * Contract test fixture exercising a module's opt-in {@link ZalavaSurfaceExtension} contributions
 * without starting a Zalava host.
 */
public final class SurfaceExtensionFixture {

  private final Map<String, ZalavaSurfaceExtension> extensions;

  private SurfaceExtensionFixture(Map<String, ZalavaSurfaceExtension> extensions) {
    this.extensions = Map.copyOf(extensions);
  }

  public static SurfaceExtensionFixture register(ZalavaModule module) {
    Objects.requireNonNull(module, "module");
    List<ZalavaSurfaceExtension> declared = module.surfaceExtensions();
    if (declared == null) {
      throw new IllegalStateException("Module surfaceExtensions() must not return null");
    }
    Map<String, ZalavaSurfaceExtension> indexed = new LinkedHashMap<>();
    for (ZalavaSurfaceExtension extension : declared) {
      Objects.requireNonNull(extension, "surfaceExtension");
      SurfaceDescriptor descriptor = Objects.requireNonNull(extension.descriptor(), "descriptor");
      if (indexed.putIfAbsent(descriptor.surfaceId(), extension) != null) {
        throw new IllegalStateException(
            "Duplicate declarative surfaceId: " + descriptor.surfaceId());
      }
    }
    return new SurfaceExtensionFixture(indexed);
  }

  public List<SurfaceDescriptor> descriptors() {
    return extensions.values().stream().map(ZalavaSurfaceExtension::descriptor).toList();
  }

  public SurfaceSnapshot render(String surfaceId, InvocationContext context) {
    ZalavaSurfaceExtension extension = requireExtension(surfaceId);
    SurfaceSnapshot snapshot =
        Objects.requireNonNull(
            extension.render(Objects.requireNonNull(context, "context")), "snapshot");
    if (!snapshot.descriptor().surfaceId().equals(surfaceId)) {
      throw new IllegalStateException(
          "Rendered snapshot surfaceId mismatch: expected "
              + surfaceId
              + " but got "
              + snapshot.descriptor().surfaceId());
    }
    return snapshot;
  }

  public SurfaceActionResult invokeAction(
      String surfaceId, String actionId, Map<String, String> values, InvocationContext context) {
    ZalavaSurfaceExtension extension = requireExtension(surfaceId);
    if (!extension.descriptor().hasAction(actionId)) {
      throw new IllegalArgumentException(
          "Action " + actionId + " is not declared by surface " + surfaceId);
    }
    SurfaceActionRequest request = new SurfaceActionRequest(surfaceId, actionId, values, context);
    return Objects.requireNonNull(extension.handleAction(request), "actionResult");
  }

  private ZalavaSurfaceExtension requireExtension(String surfaceId) {
    ZalavaSurfaceExtension extension = extensions.get(surfaceId);
    if (extension == null) {
      throw new IllegalArgumentException("Unknown declarative surfaceId: " + surfaceId);
    }
    return extension;
  }
}
