package org.zalava.api.extensions.surfaces;

import java.util.Map;
import java.util.Objects;

/** Structured outcome returned by a module after handling a declared surface action. */
public record SurfaceActionResult(
    Status status,
    String message,
    Map<String, String> fieldErrors,
    SurfaceSnapshot updatedSnapshot) {

  public enum Status {
    ACCEPTED,
    VALIDATION_FAILED,
    REJECTED
  }

  public SurfaceActionResult {
    Objects.requireNonNull(status, "status");
    message = message == null ? "" : message;
    fieldErrors = fieldErrors == null ? Map.of() : Map.copyOf(fieldErrors);
    if (status == Status.ACCEPTED && updatedSnapshot == null) {
      throw new IllegalArgumentException("ACCEPTED action result must provide updatedSnapshot");
    }
  }

  public static SurfaceActionResult accepted(String message, SurfaceSnapshot updatedSnapshot) {
    return new SurfaceActionResult(Status.ACCEPTED, message, Map.of(), updatedSnapshot);
  }

  public static SurfaceActionResult validationFailed(
      String message, Map<String, String> fieldErrors) {
    return new SurfaceActionResult(Status.VALIDATION_FAILED, message, fieldErrors, null);
  }

  public static SurfaceActionResult rejected(String message) {
    return new SurfaceActionResult(Status.REJECTED, message, Map.of(), null);
  }
}
