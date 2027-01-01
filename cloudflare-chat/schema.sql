-- Multi Agent chat sync (D1). Chats/messages/activity/artifacts only.
-- No provider API keys are ever stored here.
CREATE TABLE IF NOT EXISTS devices (
  token_hash TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS chats (
  device TEXT NOT NULL,
  chat_id TEXT NOT NULL,
  agent_id INTEGER NOT NULL DEFAULT 1,
  title TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  -- server time of the last accepted change; /sync/pull filters on it
  -- (the worker adds this column itself on databases created before it)
  synced_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (device, chat_id)
);
CREATE TABLE IF NOT EXISTS messages (
  device TEXT NOT NULL,
  chat_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  role TEXT NOT NULL,
  content TEXT NOT NULL,
  model TEXT NOT NULL DEFAULT '',
  PRIMARY KEY (device, chat_id, seq)
);
CREATE TABLE IF NOT EXISTS activity (
  device TEXT NOT NULL,
  chat_id TEXT NOT NULL,
  idx INTEGER NOT NULL,
  actor TEXT NOT NULL DEFAULT '',
  label TEXT NOT NULL DEFAULT '',
  done INTEGER NOT NULL DEFAULT 0,
  at INTEGER NOT NULL DEFAULT 0,
  at_msg INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (device, chat_id, idx)
);
CREATE TABLE IF NOT EXISTS artifacts (
  device TEXT NOT NULL,
  art_id TEXT NOT NULL,
  chat_id TEXT NOT NULL DEFAULT '',
  kind TEXT NOT NULL DEFAULT '',
  title TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  PRIMARY KEY (device, art_id)
);
CREATE INDEX IF NOT EXISTS idx_chats_device_updated ON chats (device, updated_at);
CREATE INDEX IF NOT EXISTS idx_chats_device_synced ON chats (device, synced_at);
