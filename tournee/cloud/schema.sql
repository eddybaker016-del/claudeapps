-- One row per tour. version = when it was last changed (ms), so the app can tell a corrected tour.
CREATE TABLE IF NOT EXISTS tours (
  id TEXT PRIMARY KEY,
  version INTEGER NOT NULL,
  body TEXT NOT NULL
);
