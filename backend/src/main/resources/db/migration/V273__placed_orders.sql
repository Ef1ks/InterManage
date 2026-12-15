-- Zamówienia już wysłane, z raportu Mercalys "Wejścia/Wyjścia, ruch: Zamówienie": Raport zerówek odróżnia artykuły
-- zamówione od niezamówionych. Liczy się tylko ostatnio wgrany plik sklepu; usunięcie to znacznik, do cofnięcia.
create table placed_order_imports (
    id                  uuid primary key,
    store_id            uuid         not null references stores (id),
    file_name           varchar(255) not null,
    report_generated_at timestamp,
    period_from         date         not null,
    period_to           date         not null,
    line_count          integer      not null,
    imported_by         uuid references users (id) on delete set null,
    imported_at         timestamptz  not null,
    removed_by          uuid references users (id) on delete set null,
    removed_at          timestamptz
);

create index placed_order_imports_store_idx on placed_order_imports (store_id, imported_at desc);

create table placed_order_lines (
    id        uuid primary key,
    import_id uuid           not null references placed_order_imports (id),
    itm8      varchar(13)    not null,
    ean       varchar(14),
    quantity  numeric(14, 3) not null,
    constraint placed_order_lines_uq unique (import_id, itm8)
);
