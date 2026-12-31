-- Raport anomalii inwentaryzacji: marki i artykuły z różnicami, opisane przez model AI. Ten sam raport powstaje
-- z wgranego wydruku (stocktakes) i z trwającej inwentaryzacji (store_inventories).

-- Dzień poprzedniej inwentaryzacji: od niego liczą się dostawy i sprzedaż w raporcie. Puste: jeszcze nie wpisano.
alter table stocktakes add column previous_date date;
alter table store_inventories add column previous_date date;

-- Rejony z tabeli wyceny na końcu wydruku ("01,20"). Ramka wyboru wydruku działu jest taka sama jak całego sklepu,
-- więc tylko stąd wiadomo, co wydruk obejmuje. Puste: wydruki sprzed tej zmiany.
alter table stocktake_imports add column regions varchar(400);

create table stocktake_anomaly_reports (
    id             uuid primary key,
    store_id       uuid         not null references stores (id),
    -- Dokładnie jedno źródło.
    stocktake_id   uuid references stocktakes (id),
    inventory_id   uuid references store_inventories (id),
    regions        varchar(400) not null, -- "01" albo "20,21"
    status         varchar(10)  not null, -- RUNNING, DONE, FAILED
    error          varchar(300),
    previous_date  date         not null,
    -- Skrót różnic, z których powstał raport: inny niż teraz znaczy, że są nowsze dane.
    articles_hash  varchar(64)  not null,
    content        text,                  -- gotowy raport (JSON)
    created_by     uuid references users (id) on delete set null,
    created_at     timestamptz  not null,
    finished_at    timestamptz,
    constraint stocktake_anomaly_reports_source check (num_nonnulls(stocktake_id, inventory_id) = 1)
);

create index stocktake_anomaly_reports_stocktake on stocktake_anomaly_reports (stocktake_id, regions, created_at desc)
    where stocktake_id is not null;
create index stocktake_anomaly_reports_inventory on stocktake_anomaly_reports (inventory_id, regions, created_at desc)
    where inventory_id is not null;

-- "Sprawdzone" przy marce albo artykule. Klucz pozycji zostaje ten sam w następnym raporcie tej inwentaryzacji.
-- Odznaczenie to znacznik.
create table stocktake_anomaly_checks (
    id           uuid primary key,
    source_id    uuid         not null, -- stocktakes.id albo store_inventories.id
    item_key     varchar(200) not null,
    checked_by   uuid references users (id) on delete set null,
    checked_at   timestamptz  not null,
    undone_by    uuid references users (id) on delete set null,
    undone_at    timestamptz
);

create unique index stocktake_anomaly_checks_active on stocktake_anomaly_checks (source_id, item_key)
    where undone_at is null;
