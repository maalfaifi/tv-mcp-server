-- Plans: Free, or Pro until a date (docs/architecture/subscriptions-proposal.md). Times are epoch milliseconds.

ALTER TABLE users ADD COLUMN pro_until INTEGER;  -- NULL or past = free

CREATE TABLE coupons (
  id TEXT PRIMARY KEY,                  -- cpn_<random>
  code_hash TEXT NOT NULL UNIQUE,       -- sha256(normalized code); the code itself is never stored
  label TEXT,                           -- owner's note, e.g. "reddit batch"
  days INTEGER NOT NULL CHECK (days >= 1),
  max_uses INTEGER NOT NULL CHECK (max_uses >= 1),
  redeem_by INTEGER,                    -- NULL = the code does not expire
  revoked_at INTEGER,
  created_at INTEGER NOT NULL
);

CREATE TABLE coupon_redemptions (
  id TEXT PRIMARY KEY,
  coupon_id TEXT NOT NULL REFERENCES coupons(id),
  user_id TEXT REFERENCES users(id) ON DELETE SET NULL,  -- a deleted account still counts as a use
  redeemed_at INTEGER NOT NULL,
  UNIQUE (coupon_id, user_id)           -- once per user per code
);
