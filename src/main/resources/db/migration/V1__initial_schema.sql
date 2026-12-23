CREATE TABLE uploads (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  upload_number TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  source_file_name TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'RECEIVED'
);
CREATE TABLE cards (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  game TEXT NOT NULL,
  canonical_name TEXT,
  catalog_identifier TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE card_printings (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  card_id INTEGER NOT NULL REFERENCES cards(id),
  set_name TEXT,
  language TEXT,
  rarity TEXT,
  image_path TEXT,
  UNIQUE(card_id, set_name, language, rarity)
);
CREATE TABLE upload_cards (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  upload_id INTEGER NOT NULL REFERENCES uploads(id),
  printing_id INTEGER REFERENCES card_printings(id),
  page_number INTEGER NOT NULL,
  identification_status TEXT NOT NULL DEFAULT 'PENDING',
  quantity INTEGER NOT NULL DEFAULT 1,
  unit_price REAL,
  currency TEXT,
  UNIQUE(upload_id, page_number)
);
CREATE INDEX idx_upload_cards_upload ON upload_cards(upload_id);
CREATE INDEX idx_upload_cards_status ON upload_cards(identification_status);
