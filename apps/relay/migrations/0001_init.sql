-- tvmcp relay schema (A25). Times are epoch milliseconds. Secrets are stored only as SHA-256 hex.

CREATE TABLE users (
  id TEXT PRIMARY KEY,                  -- usr_<random>
  name TEXT NOT NULL,                   -- display name, the account label shown on the TV
  webauthn_user_id TEXT NOT NULL UNIQUE, -- base64url user handle given to authenticators
  created_at INTEGER NOT NULL
);

CREATE TABLE passkeys (
  id TEXT PRIMARY KEY,                  -- credential id, base64url
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  public_key BLOB NOT NULL,
  counter INTEGER NOT NULL DEFAULT 0,
  transports TEXT,                      -- JSON array
  device_type TEXT,
  backed_up INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  last_used_at INTEGER
);
CREATE INDEX passkeys_user ON passkeys(user_id);

CREATE TABLE sessions (
  id_hash TEXT PRIMARY KEY,             -- sha256 of the cookie value
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX sessions_user ON sessions(user_id);

-- One pending WebAuthn ceremony per row, referenced by a short-lived cookie (hashed here).
CREATE TABLE webauthn_challenges (
  id_hash TEXT PRIMARY KEY,
  kind TEXT NOT NULL,                   -- signup | login | add
  challenge TEXT NOT NULL,
  user_id TEXT,                         -- add: the signed-in user
  name TEXT,                            -- signup: the chosen display name
  webauthn_user_id TEXT,                -- signup/add: the user handle
  expires_at INTEGER NOT NULL
);

CREATE TABLE tvs (
  tv_id TEXT PRIMARY KEY,               -- tv_<26 chars>
  secret_hash TEXT NOT NULL,
  name TEXT NOT NULL,
  model TEXT,
  contract TEXT,
  server TEXT,
  created_at INTEGER NOT NULL,
  last_seen INTEGER
);

CREATE TABLE user_tvs (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  tv_id TEXT NOT NULL REFERENCES tvs(tv_id) ON DELETE CASCADE,
  slug TEXT NOT NULL,                   -- the `tv` argument, e.g. living_room
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, tv_id),
  UNIQUE (user_id, slug)
);
CREATE INDEX user_tvs_tv ON user_tvs(tv_id);

CREATE TABLE pairings (
  device_code_hash TEXT PRIMARY KEY,
  user_code TEXT NOT NULL UNIQUE,       -- 8 chars, no dash
  model TEXT,
  contract TEXT,
  server TEXT,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  interval_s INTEGER NOT NULL DEFAULT 3,
  last_poll_at INTEGER,
  approved_by TEXT REFERENCES users(id) ON DELETE CASCADE,
  tv_name TEXT,
  denied INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX pairings_expires ON pairings(expires_at);

-- Fixed-window counters, key = "<bucket>:<subject>".
CREATE TABLE rate_limits (
  key TEXT PRIMARY KEY,
  window_start INTEGER NOT NULL,
  count INTEGER NOT NULL
);
