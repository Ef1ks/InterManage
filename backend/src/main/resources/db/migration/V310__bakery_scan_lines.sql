-- Weryfikacja piekarni: pozycje odczytane ze skanu WZ zostają przy skanie, żeby pracownik mógł później przypiąć
-- pozycję do innego artykułu (automat nie dopasował albo dopasował błędnie). source: AI = dopasował model,
-- REMEMBERED = z zapamiętanej nazwy dostawcy, MANUAL = wybrał pracownik. product_id null = bez artykułu.
-- Ponowny odczyt tego samego skanu nie usuwa poprzednich pozycji, tylko oznacza je replaced_at.
create table bakery_wz_scan_lines (
    id              uuid primary key,
    scan_id         uuid         not null references bakery_wz_scans (id),
    position        int          not null,
    name            varchar(255) not null,
    quantity        numeric(12, 3),
    return_quantity numeric(12, 3),
    note            text,
    product_id      uuid references products (id),
    source          varchar(16)  not null,
    assigned_by     uuid references users (id) on delete set null,
    assigned_at     timestamptz,
    created_at      timestamptz  not null,
    replaced_at     timestamptz
);

create index bakery_wz_scan_lines_scan_idx on bakery_wz_scan_lines (scan_id) where replaced_at is null;

-- Nazwa pozycji z WZ dostawcy przypięta przez pracownika do artykułu: kolejny odczyt skanu tego dostawcy bierze ją
-- przed dopasowaniem modelu. name_key = nazwa bez polskich liter, małymi literami, same litery i cyfry ze spacjami.
-- product_id null = pozycja świadomie bez artykułu. Zmiana przypięcia to znacznik removed_at i nowy wiersz.
create table bakery_scan_names (
    id          uuid primary key,
    store_id    uuid         not null references stores (id),
    supplier_id uuid         not null references suppliers (id),
    name_key    varchar(255) not null,
    name        varchar(255) not null,
    product_id  uuid references products (id),
    created_by  uuid references users (id) on delete set null,
    created_at  timestamptz  not null,
    removed_by  uuid references users (id) on delete set null,
    removed_at  timestamptz
);

create unique index bakery_scan_names_uq on bakery_scan_names (supplier_id, name_key) where removed_at is null;
