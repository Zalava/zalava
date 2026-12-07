package org.zalava.api.extensions.surfaces;

import java.util.Map;
import java.util.Objects;
import org.zalava.api.InvocationContext;

/** Host-validated action invocation delivered to a {@link ZalavaSurfaceExtension}. */
public record SurfaceActionRequest(
    String surfaceId, String actionId, Map<String, String> values, InvocationContext context) {
  public SurfaceActionRequest {
    Objects.requireNonNull(surfaceId, "surfaceId");
    Objects.requireNonNull(actionId, "actionId");
    Objects.requireNonNull(context, "context");
    values = values == null ? Map.of() : Map.copyOf(values);
  }
}
