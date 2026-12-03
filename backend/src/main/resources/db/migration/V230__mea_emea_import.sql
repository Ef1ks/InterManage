-- Jednorazowe przeniesienie historii zamówień MEA z eMEA (lokalna baza mea.db sklepu) przy przejściu na aplikację.
-- Przeglądarka czyta mea.db (ok. 700 MB, więc nie idzie na serwer) i wysyła tylko zamówienia: numer MEA, chwilę
-- wysyłki z eMEA (gazetki.data_sent) i kartony R1-R4 każdej pozycji. Serwer składa z nich plik V… jak przy zamówieniu
-- z aplikacji i zapisuje je w mea_orders z saved_at = chwila wysyłki, więc dokument MEA, zakładki listy i karta
-- artykułu widzą je jak zamówienia z aplikacji. Wczytanie jest dopisywaniem: zamówienie z tą samą chwilą wysyłki
-- tego MEA w sklepie nie wchodzi drugi raz.
create table mea_emea_imports (
    id            uuid primary key      default gen_random_uuid(),
    store_id      uuid         not null references stores (id),
    file_name     varchar(255) not null,
    orders        integer      not null default 0,
    skipped       integer      not null default 0,
    invalid       integer      not null default 0,
    colis         integer      not null default 0,
    first_sent_at timestamptz,
    last_sent_at  timestamptz,
    imported_by   uuid references users (id) on delete set null,
    imported_at   timestamptz  not null default now()
);

create index mea_emea_imports_store on mea_emea_imports (store_id, imported_at desc);

alter table mea_orders
    add column emea_import_id uuid references mea_emea_imports (id);

create unique index mea_orders_emea_unique on mea_orders (store_id, number, saved_at)
    where emea_import_id is not null;
