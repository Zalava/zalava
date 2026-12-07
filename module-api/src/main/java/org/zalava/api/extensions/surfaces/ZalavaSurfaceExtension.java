package org.zalava.api.extensions.surfaces;

import org.zalava.api.InvocationContext;

/**
 * Opt-in contract for modules contributing deterministic, host-rendered declarative surfaces.
 *
 * <p>Modules supply typed data snapshots and handle declared action IDs under host authorization,
 * CSRF, and single-use token verification. Modules never supply arbitrary frontend code or register
 * third-party UI components through this contract.
 */
public interface ZalavaSurfaceExtension {

  SurfaceDescriptor descriptor();

  SurfaceSnapshot render(InvocationContext context);

  default SurfaceActionResult handleAction(SurfaceActionRequest request) {
    return SurfaceActionResult.rejected(
        "Surface " + descriptor().surfaceId() + " does not accept actions.");
  }
}
