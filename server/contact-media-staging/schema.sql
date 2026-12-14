-- Additive staging schema. Deliberately does not create/alter production auth tables.
CREATE TABLE IF NOT EXISTS partner_contact_media (
  space TEXT NOT NULL,
  id TEXT NOT NULL,
  sender TEXT NOT NULL,
  object_key TEXT NOT NULL UNIQUE,
  digest TEXT NOT NULL,
  size INTEGER NOT NULL CHECK(size BETWEEN 29 AND 8388608),
  state TEXT NOT NULL CHECK(state IN ('pending','ready','purging')),
  pending_until INTEGER NOT NULL,
  expires INTEGER NOT NULL,
  PRIMARY KEY(space,id)
);
CREATE INDEX IF NOT EXISTS partner_contact_media_expiry
  ON partner_contact_media(expires);
CREATE INDEX IF NOT EXISTS partner_contact_media_pending
  ON partner_contact_media(state,pending_until);
CREATE TABLE IF NOT EXISTS partner_contact_media_rate (
  actor TEXT PRIMARY KEY,
  minute INTEGER NOT NULL,
  count INTEGER NOT NULL
);
