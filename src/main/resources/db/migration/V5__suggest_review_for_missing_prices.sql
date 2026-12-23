UPDATE upload_cards
SET review_suggested = 1
WHERE identification_status = 'IDENTIFIED'
  AND (unit_price IS NULL OR unit_price <= 0);
