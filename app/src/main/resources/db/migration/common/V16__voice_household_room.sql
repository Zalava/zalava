CREATE TABLE zalava_voice_household_room (
  room_id VARCHAR(200) PRIMARY KEY,
  revision BIGINT NOT NULL CHECK (revision > 0),
  status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
  credential_digest VARCHAR(64) NOT NULL,
  policy TEXT NOT NULL
);
