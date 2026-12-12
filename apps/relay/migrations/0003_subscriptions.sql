-- Pro bought through PayPal (docs/architecture/subscriptions-proposal.md#payments). A copy of what PayPal says, written
-- only by src/subscriptions.ts. Times are epoch milliseconds.

CREATE TABLE subscriptions (
  id TEXT PRIMARY KEY,                  -- PayPal's id, I-<...>
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  plan TEXT NOT NULL CHECK (plan IN ('monthly', 'yearly')),
  status TEXT NOT NULL,                 -- PayPal's: ACTIVE | SUSPENDED | CANCELLED | EXPIRED
  paid_until INTEGER,                   -- NULL = no payment confirmed yet
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX subscriptions_user ON subscriptions(user_id);
