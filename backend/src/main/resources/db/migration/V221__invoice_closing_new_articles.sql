-- Faktura w kolejce do zamknięcia, do której zapisano plik CADBEZP z nowymi artykułami (spoza kartoteki i bez
-- oczekującego szkicu). new_articles_export_id: ostatni taki plik, new_articles_confirmed_at: pracownik potwierdził,
-- że je wprowadził (albo wczytał je komputer sklepu). Bez potwierdzenia „Zamknij faktury” pyta o nie przed zamknięciem.
alter table data_entry_invoice_closings
    add column new_articles_export_id    uuid references product_file_exports (id),
    add column new_articles_confirmed_at timestamptz;
