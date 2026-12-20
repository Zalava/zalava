package org.zalava.assistant.voice.household.domain;

import java.util.Locale;
import java.util.Set;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;

/** Default-deny eligibility policy for tools exposed to shared household room sessions. */
public final class HouseholdRoomToolPolicy {
  private static final Set<String> BLOCKED_TYPES =
      Set.of(
          "filesystem-root",
          "web-browser",
          "docker",
          "mcp-service",
          "tasks",
          "host-read",
          "host-callback");
  private static final Set<String> BLOCKED_TAGS =
      Set.of(
          "legacy",
          "legacy_enabled",
          "broad-access",
          "shell",
          "unrestricted-host",
          "admin",
          "instance-global",
          "disabled",
          "incompatible",
          "integrity-unverified",
          "untrusted",
          "filesystem",
          "browser-session",
          "docker",
          "mcp-service",
          "tasks");

  private HouseholdRoomToolPolicy() {}

  public static boolean eligible(ZalavaProvider provider, ZalavaToolDescriptor tool) {
    if (provider == null || tool == null) return false;
    ProviderDescriptor descriptor = provider.descriptor();
    if (descriptor == null
        || provider.capabilities() == null
        || !provider.capabilities().supportsTools()) return false;
    if (descriptor.scope() == null || descriptor.scope().isEmpty()) return false;
    if (!validIdentifier(tool.name())) return false;
    String providerType = normalize(descriptor.providerType());
    if (BLOCKED_TYPES.contains(providerType)) return false;
    if (hasBlockedTag(descriptor.policyTags()) || hasBlockedTag(tool.policyTags())) return false;
    return true;
  }

  private static boolean hasBlockedTag(Iterable<String> tags) {
    if (tags == null) return false;
    for (String tag : tags) {
      if (tag != null && BLOCKED_TAGS.contains(normalize(tag))) return true;
    }
    return false;
  }

  private static String normalize(String value) {
    return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
  }

  private static boolean validIdentifier(String value) {
    return value != null
        && !value.isBlank()
        && value.length() <= 200
        && value.equals(value.trim())
        && value.indexOf('*') < 0
        && value.codePoints().noneMatch(Character::isISOControl);
  }
}
