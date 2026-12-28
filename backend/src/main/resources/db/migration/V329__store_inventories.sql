-- Inwentura prowadzona w Mercalys (Magazyn i dane → Inwentaryzacja): numer, który makro wybiera przy wczytywaniu plików
-- inwentaryzacji, i początek liczenia. Pliki należą do niej po dacie wgrania (collector_files.loaded_at), bez
-- powiązania. W sklepie trwa najwyżej jedna; zakończenie da się cofnąć.
create table store_inventories (
    id         uuid primary key,
    store_id   uuid        not null references stores (id),
    number     integer     not null check (number between 1 and 99999999),
    name       varchar(100),
    started_at timestamptz not null,
    closed_at  timestamptz,
    closed_by  uuid references users (id) on delete set null,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null
);

create unique index store_inventories_open on store_inventories (store_id) where closed_at is null;
create index store_inventories_store on store_inventories (store_id, started_at desc);
