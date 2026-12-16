-- Discovery, presence privacy and Minecraft account linking.
-- discoverable: who can find this user in search/suggestions: everyone | friends_of_friends | nobody (friends only)
ALTER TABLE users ADD COLUMN discoverable VARCHAR(20) NOT NULL DEFAULT 'everyone';
-- show_status: who sees online/away/busy and activity: everyone | friends | nobody
ALTER TABLE users ADD COLUMN show_status VARCHAR(16) NOT NULL DEFAULT 'friends';
-- show_activity: whether "In Minecraft" / "Using CraftPhone" is shown to those who may see the status
ALTER TABLE users ADD COLUMN show_activity BOOLEAN NOT NULL DEFAULT TRUE;
-- share_server: who may see the Minecraft server address: everyone | friends | nobody
ALTER TABLE users ADD COLUMN share_server VARCHAR(16) NOT NULL DEFAULT 'nobody';
ALTER TABLE users ADD COLUMN show_mutuals BOOLEAN NOT NULL DEFAULT TRUE;
-- allow_encounters: players who were really on the same Minecraft server may see this user under "recently met"
ALTER TABLE users ADD COLUMN allow_encounters BOOLEAN NOT NULL DEFAULT TRUE;
-- show_held_phone: players on the same server may see the phone in this user's hand
ALTER TABLE users ADD COLUMN show_held_phone BOOLEAN NOT NULL DEFAULT TRUE;
-- Only ever set after Mojang's session server confirmed the link; never from user input alone.
ALTER TABLE users ADD COLUMN mc_uuid VARCHAR(36);
ALTER TABLE users ADD COLUMN mc_name VARCHAR(16);
ALTER TABLE users ADD COLUMN mc_verified_at BIGINT;
CREATE UNIQUE INDEX users_mc_uuid ON users (mc_uuid);

CREATE TABLE encounters (
    user_id   BIGINT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    other_id  BIGINT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    last_seen BIGINT NOT NULL,
    PRIMARY KEY (user_id, other_id)
);
CREATE INDEX encounters_recent ON encounters (user_id, last_seen);
