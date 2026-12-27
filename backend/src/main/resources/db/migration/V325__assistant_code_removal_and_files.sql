-- Usunięcie kodu EAN z artykułu z asystenta: zlecenie jak dopięcie kodu (makro CODE_LINK), tylko w drugą stronę.
ALTER TABLE product_code_links ADD COLUMN removal boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN product_code_links.removal IS 'Kod ma zniknąć z artykułu itm8 (a nie zostać dopięty)';

-- Kod PLU: samo usunięcie (bez zakładania nowego) i pola Karty PLU do wyczyszczenia.
ALTER TABLE plu_code_requests ADD COLUMN remove_plu boolean NOT NULL DEFAULT false;
ALTER TABLE plu_code_requests ADD COLUMN clear_fields varchar(100);
COMMENT ON COLUMN plu_code_requests.remove_plu IS 'Makro tylko usuwa kod PLU, nowego nie zakłada';
COMMENT ON COLUMN plu_code_requests.clear_fields IS 'Pola Karty PLU do wyczyszczenia po przecinku: COMPOSITION, PRODUCER, STORAGE, SHELF_LIFE';

-- Asystent przyjmuje też Excel, Word, CSV i inne pliki: ich typ MIME jest dłuższy niż 50 znaków.
ALTER TABLE assistant_photos ALTER COLUMN content_type TYPE varchar(120);
ALTER TABLE assistant_photos ADD COLUMN file_name varchar(200);
COMMENT ON COLUMN assistant_photos.file_name IS 'Nazwa pliku od osoby (puste w starszych rozmowach)';
