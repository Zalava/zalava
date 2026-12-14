package org.zalava.assistant.voice.household.domain;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/** Hash-only verifier for a high-entropy room credential; it is never an account password. */
public final class HouseholdCredential {
  private static final int TOKEN_BYTES = 32;
  private static final int DIGEST_BYTES = 32;
  private static final int TOKEN_LENGTH = 43;
  private final byte[] digest;

  private HouseholdCredential(byte[] digest) {
    if (digest == null || digest.length != DIGEST_BYTES)
      throw new IllegalArgumentException("invalid credential digest");
    this.digest = digest.clone();
  }

  public static Issued issue(SecureRandom random) {
    Objects.requireNonNull(random, "random");
    byte[] secret = new byte[TOKEN_BYTES];
    try {
      random.nextBytes(secret);
      String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
      return new Issued(token, new HouseholdCredential(hash(secret)));
    } finally {
      Arrays.fill(secret, (byte) 0);
    }
  }

  public static HouseholdCredential fromDigest(byte[] digest) {
    return new HouseholdCredential(digest);
  }

  public byte[] digest() {
    return digest.clone();
  }

  public boolean verifies(String token) {
    if (token == null || token.length() != TOKEN_LENGTH) return false;
    try {
      byte[] secret = Base64.getUrlDecoder().decode(token);
      try {
        if (secret.length != TOKEN_BYTES
            || !Base64.getUrlEncoder().withoutPadding().encodeToString(secret).equals(token))
          return false;
        return MessageDigest.isEqual(digest, hash(secret));
      } finally {
        Arrays.fill(secret, (byte) 0);
      }
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  private static byte[] hash(byte[] secret) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(secret);
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 is unavailable", unavailable);
    }
  }

  /** The verifier and this object's string form do not expose the issued token. */
  public static final class Issued {
    private final String token;
    private final HouseholdCredential verifier;

    private Issued(String token, HouseholdCredential verifier) {
      this.token = token;
      this.verifier = verifier;
    }

    public String token() {
      return token;
    }

    public HouseholdCredential verifier() {
      return verifier;
    }

    @Override
    public String toString() {
      return "HouseholdCredential.Issued[redacted]";
    }
  }
}
