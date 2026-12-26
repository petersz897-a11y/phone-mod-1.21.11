-- Minecraft servers connected through the plugin. Their accounts come from craftphone.peers in the config file.
ALTER TABLE users ADD COLUMN bridge BOOLEAN NOT NULL DEFAULT FALSE;

-- Up to where a member's device has received the messages. Shown to the others only in chats with a connected server.
ALTER TABLE conversation_members ADD COLUMN last_delivered_seq BIGINT NOT NULL DEFAULT 0;

-- Up to where a device has processed the log, so that key changes everybody has can be emptied.
ALTER TABLE e2ee_group_devices ADD COLUMN seen_entry BIGINT NOT NULL DEFAULT 0;
