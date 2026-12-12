-- IR remotes through a Tuya (Smart Life) IR hub (src/tuya.ts, src/ir.ts): one Tuya cloud project per user. Times are
-- epoch milliseconds.

CREATE TABLE tuya_links (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  region TEXT NOT NULL,                 -- data center key, src/tuya.ts REGIONS
  access_id TEXT NOT NULL,              -- the project's Access ID (client_id), not secret
  secret_enc TEXT NOT NULL,             -- the Access Secret, AES-GCM with TUYA_KEY_SECRET, bound to user_id and access_id
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
