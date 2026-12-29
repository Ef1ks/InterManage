-- Dzień zatrzymania stanów inwentury: policzone ilości porównujemy ze stanem z pierwszego raportu kartoteki z tego
-- dnia (albo pierwszego późniejszego). Do tego czasu strona pokazuje stan z ostatniego raportu, a potem zapisany tutaj,
-- więc kolejne raporty go nie zmieniają.
alter table store_inventories add column stock_date date;
update store_inventories set stock_date = (started_at at time zone 'Europe/Warsaw')::date;
alter table store_inventories alter column stock_date set not null;
-- Tylko dla poprzedniej wersji serwera, która w trakcie wdrożenia jeszcze zapisuje bez tej kolumny.
alter table store_inventories alter column stock_date set default current_date;

-- Zatrzymane stany. Zmiana dnia odpina zatrzymane stany od inwentury, ale ich nie usuwa: powrót do tego dnia je przywraca.
create table store_inventory_snapshots (
    id           uuid primary key,
    inventory_id uuid        not null references store_inventories (id),
    stock_date   date        not null,
    -- Czas wygenerowania raportu, z którego są stany (czas sklepu).
    report_at    timestamp   not null,
    -- Zatrzymane przy zakończeniu inwentury, bez raportu z tego dnia: ponowne otwarcie je odpina.
    closing      boolean     not null,
    created_at   timestamptz not null
);

create index store_inventory_snapshots_inventory on store_inventory_snapshots (inventory_id, stock_date, created_at desc);

-- Artykuły w chwili zatrzymania: późniejsza zmiana nazwy, ceny albo artykułu pod tym ITM8 nie zmienia wyniku inwentury.
create table store_inventory_stocks (
    snapshot_id    uuid           not null references store_inventory_snapshots (id),
    itm8           varchar(13)    not null,
    ean            varchar(14),
    name           varchar(255),
    -- Kod podrodziny, 6 cyfr.
    nomenclature   varchar(6),
    purchase_price numeric(12, 4),
    stock          numeric(14, 3) not null,
    primary key (snapshot_id, itm8)
);

alter table store_inventories add column snapshot_id uuid references store_inventory_snapshots (id);
