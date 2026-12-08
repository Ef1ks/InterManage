-- Karta PLU: kody kreskowe odczytane z etykiety (poprawne EAN-y, rozdzielone spacją) i czy artykuł znalazł się po
-- nich (wtedy propozycje AI nie są potrzebne).
alter table plu_card_requests
    add column barcodes      varchar(200),
    add column barcode_match boolean not null default false;
