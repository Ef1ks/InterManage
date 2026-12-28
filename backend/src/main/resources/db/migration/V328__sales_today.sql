-- Sprzedaż trwającego dnia z raportu Mercalys, pobieranego co godzinę. Dzień niepełny nie trafia do sales (zapisanej
-- sprzedaży się nie zmienia), więc ma swoje miejsce: sklep trzyma tylko ostatni odczyt, zastępowany następnym.
create table sales_today (
    store_id     uuid primary key references stores (id),
    day          date        not null,
    generated_at timestamp   not null, -- z nagłówka raportu, czas sklepu
    imported_at  timestamptz not null
);

create table sales_today_lines (
    store_id         uuid           not null references sales_today (store_id),
    itm8             varchar(13)    not null,
    quantity         numeric(14, 3) not null,
    cost_value       numeric(14, 2) not null,
    sale_value_gross numeric(14, 2) not null,
    margin_value     numeric(14, 2) not null,
    primary key (store_id, itm8)
);
