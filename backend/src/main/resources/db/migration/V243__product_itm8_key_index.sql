-- Wyszukiwarka kartoteki: początek ITM8 bez zer wiodących (ITM8 jest zapisany na 13 znakach z zerami, a w sklepie
-- wpisuje się go bez nich). Razem z products_store_ean_key_idx i product_codes_current_ean_key_idx zeskanowany kod
-- znajduje artykuł po indeksach zamiast przeglądać całą kartotekę (sklep 09575: 0,55 s na zapytanie).
create index products_store_itm8_key_idx on products (store_id, ltrim(itm8, '0'));
