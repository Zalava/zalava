package org.zalava.capabilities.management.application.port.out;

import java.util.List;

/** Read-only catalog listing and release lookup for management inspection. */
public interface CatalogListing {

  List<CatalogModule> modules();

  List<CatalogRelease> releases(String moduleId);

  record CatalogModule(String moduleId, String displayName, String description) {}

  record CatalogRelease(String version, String releaseTag) {}
}
