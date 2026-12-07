package org.zalava.api.extensions.surfaces;

/** Host-enforced access policy for a module-contributed declarative surface. */
public enum SurfaceAccessPolicy {
  /** Only enabled administrator actors may discover, render, or invoke actions on this surface. */
  ADMIN_ONLY,
  /** Any authenticated actor may render this surface and invoke actions within their own scope. */
  AUTHENTICATED_ACTOR
}
