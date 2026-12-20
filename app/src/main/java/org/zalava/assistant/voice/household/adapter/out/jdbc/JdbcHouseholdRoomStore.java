package org.zalava.assistant.voice.household.adapter.out.jdbc;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.zalava.assistant.voice.household.adapter.out.jdbc.HouseholdPolicyCodec.Policy;
import org.zalava.assistant.voice.household.application.HouseholdActionExecutor;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator;
import org.zalava.assistant.voice.household.application.RoomProvisioning;
import org.zalava.assistant.voice.household.domain.HouseholdCredential;
import org.zalava.assistant.voice.household.domain.HouseholdScope;

/** Durable room policy and hash-only credential, with a row lock held through each lease. */
public final class JdbcHouseholdRoomStore implements RoomProvisioning.Store {
  private final DataSource dataSource;
  private final HouseholdPolicyCodec codec = new HouseholdPolicyCodec();

  public JdbcHouseholdRoomStore(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource);
  }

  public HouseholdAuthenticator.CredentialLeases credentials() {
    return room -> acquire(room).map(lease -> lease);
  }

  public HouseholdActionExecutor.ScopeLeases scopes() {
    return room -> acquire(room).map(lease -> lease);
  }

  @Override
  public List<HouseholdScope> list() {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                "select room_id, revision, status, policy from zalava_voice_household_room order by room_id");
        ResultSet rows = statement.executeQuery()) {
      List<HouseholdScope> rooms = new ArrayList<>();
      while (rows.next()) {
        Policy policy = codec.decodePolicy(rows.getString("policy"));
        rooms.add(
            new HouseholdScope(
                rows.getString("room_id"),
                rows.getLong("revision"),
                HouseholdScope.Status.valueOf(rows.getString("status")),
                policy.rules(),
                policy.conversational(),
                policy.toolGrants()));
      }
      return List.copyOf(rooms);
    } catch (SQLException failure) {
      throw new IllegalStateException("Unable to list room authority", failure);
    }
  }

  /** Called only by an authorized provisioning boundary, never by the room credential. */
  public void create(HouseholdScope scope, HouseholdCredential credential) {
    Objects.requireNonNull(scope);
    if (scope.revision() != 1 || scope.status() != HouseholdScope.Status.ACTIVE)
      throw new IllegalArgumentException("new room must start active at revision one");
    Objects.requireNonNull(credential);
    String policy =
        codec.encodePolicy(new Policy(scope.rules(), scope.conversational(), scope.toolGrants()));
    int created =
        write(
            connection -> {
              try (PreparedStatement statement =
                  connection.prepareStatement(
                      "insert into zalava_voice_household_room (room_id, revision, status, credential_digest, policy) values (?, ?, ?, ?, ?) on conflict (room_id) do nothing")) {
                statement.setString(1, scope.roomId());
                statement.setLong(2, scope.revision());
                statement.setString(3, scope.status().name());
                statement.setString(4, HexFormat.of().formatHex(credential.digest()));
                statement.setString(5, policy);
                return statement.executeUpdate();
              }
            });
    if (created != 1) throw new RoomProvisioning.Conflict();
  }

  /** Every credential, policy or status change increments the revision exactly once. */
  public boolean replace(
      long expectedRevision, HouseholdScope scope, HouseholdCredential credential) {
    Objects.requireNonNull(scope);
    Objects.requireNonNull(credential);
    if (expectedRevision < 1
        || expectedRevision == Long.MAX_VALUE
        || scope.revision() != expectedRevision + 1)
      throw new IllegalArgumentException("room revision must increase by one");
    String policy =
        codec.encodePolicy(new Policy(scope.rules(), scope.conversational(), scope.toolGrants()));
    return write(
            connection -> {
              try (PreparedStatement statement =
                  connection.prepareStatement(
                      "update zalava_voice_household_room set revision = ?, status = ?, credential_digest = ?, policy = ? where room_id = ? and revision = ?")) {
                statement.setLong(1, scope.revision());
                statement.setString(2, scope.status().name());
                statement.setString(3, HexFormat.of().formatHex(credential.digest()));
                statement.setString(4, policy);
                statement.setString(5, scope.roomId());
                statement.setLong(6, expectedRevision);
                return statement.executeUpdate();
              }
            })
        == 1;
  }

  private int write(SqlWrite action) {
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try {
        int changed = action.apply(connection);
        connection.commit();
        return changed;
      } catch (SQLException | RuntimeException failure) {
        try {
          connection.rollback();
        } catch (SQLException cleanup) {
          failure.addSuppressed(cleanup);
        }
        throw failure;
      }
    } catch (SQLException failure) {
      throw new IllegalStateException("Unable to persist room authority", failure);
    }
  }

  @FunctionalInterface
  private interface SqlWrite {
    int apply(Connection connection) throws SQLException;
  }

  private Optional<Lease> acquire(String roomId) {
    if (roomId == null || roomId.isBlank() || roomId.length() > 200) return Optional.empty();
    Connection connection = null;
    try {
      connection = dataSource.getConnection();
      connection.setAutoCommit(false);
      try (PreparedStatement statement =
          connection.prepareStatement(
              "select room_id, revision, status, credential_digest, policy from zalava_voice_household_room where room_id = ? for update")) {
        statement.setString(1, roomId);
        try (ResultSet row = statement.executeQuery()) {
          if (!row.next()) {
            connection.rollback();
            connection.close();
            return Optional.empty();
          }
          Policy policy = codec.decodePolicy(row.getString("policy"));
          var scope =
              new HouseholdScope(
                  row.getString("room_id"),
                  row.getLong("revision"),
                  HouseholdScope.Status.valueOf(row.getString("status")),
                  policy.rules(),
                  policy.conversational(),
                  policy.toolGrants());
          var credential =
              HouseholdCredential.fromDigest(
                  HexFormat.of().parseHex(row.getString("credential_digest")));
          return Optional.of(new Lease(connection, scope, credential));
        }
      }
    } catch (SQLException | RuntimeException failure) {
      if (connection != null) {
        try {
          connection.rollback();
        } catch (SQLException ignored) {
          failure.addSuppressed(ignored);
        }
        try {
          connection.close();
        } catch (SQLException ignored) {
          failure.addSuppressed(ignored);
        }
      }
      throw new IllegalStateException("Unable to load room authority", failure);
    }
  }

  private static final class Lease
      implements HouseholdAuthenticator.CredentialLease, HouseholdActionExecutor.ScopeLease {
    private final Connection connection;
    private final HouseholdScope scope;
    private final HouseholdCredential credential;
    private boolean closed;

    private Lease(Connection connection, HouseholdScope scope, HouseholdCredential credential) {
      this.connection = connection;
      this.scope = scope;
      this.credential = credential;
    }

    @Override
    public HouseholdScope value() {
      return scope;
    }

    @Override
    public HouseholdScope scope() {
      return scope;
    }

    @Override
    public HouseholdCredential credential() {
      return credential;
    }

    @Override
    public void close() {
      if (closed) return;
      closed = true;
      SQLException error = null;
      try {
        connection.rollback();
      } catch (SQLException failure) {
        error = failure;
      }
      try {
        connection.close();
      } catch (SQLException failure) {
        if (error == null) error = failure;
        else error.addSuppressed(failure);
      }
      if (error != null) throw new IllegalStateException("Unable to release room authority", error);
    }
  }
}
