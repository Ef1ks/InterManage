-- Skąd jest inwentaryzacja: puste = z kolektora albo z tabeli (po collector_file_sources), PRODUCE_RECOUNT = zbiera
-- przeliczenia warzyw, dopóki ktoś jej nie wgra; czeka najwyżej jedna na sklep.
alter table collector_files add column origin varchar(20) check (origin in ('PRODUCE_RECOUNT'));

create unique index collector_files_open_recount on collector_files (store_id)
    where origin = 'PRODUCE_RECOUNT' and status = 'WAITING' and deleted_at is null;

-- Przeliczenia warzyw i owoców z listy „Do przeliczenia”: policzona ilość dopisuje się do czekającej inwentaryzacji
-- (collector_files), a tu zostaje historia. Pomyłkę poprawia kolejne przeliczenie, więc bez usuwania.
create table produce_recounts (
    id                uuid primary key,
    store_id          uuid           not null references stores (id),
    itm8              varchar(20)    not null,
    ean               varchar(20)    not null,
    name              varchar(200)   not null,
    -- Na wagę: ilości w kg, inaczej w sztukach.
    weighed           boolean        not null,
    -- Powód z listy (NEGATIVE, NOT_SELLING, OLDER_THAN_DELIVERIES); puste = artykuł spoza listy.
    reason            varchar(30),
    stock_before      numeric(12, 3) not null,
    quantity          numeric(12, 3) not null,
    unit_cost         numeric(12, 4),
    collector_file_id uuid references collector_files (id),
    counted_by        uuid references users (id) on delete set null,
    counted_at        timestamptz    not null
);

create index produce_recounts_store_idx on produce_recounts (store_id, counted_at desc);
