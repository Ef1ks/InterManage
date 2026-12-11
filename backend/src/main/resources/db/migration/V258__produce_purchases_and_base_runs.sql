-- Zakupy warzyw: warzywa (rejon 14) z dostaw z bazy i z faktur wprowadzonych do programu sklepu, do ustawienia cen.
create table produce_batches (
    id               uuid primary key,
    store_id         uuid         not null references stores (id),
    source           varchar(10)  not null,            -- BASE (dostawa z bazy), INVOICE (plik XML faktury)
    base_delivery_id uuid references base_deliveries (id),
    xml_export_id    uuid references data_entry_xml_exports (id),
    supplier_id      uuid references suppliers (id),
    supplier_name    varchar(300),
    document_number  varchar(100),
    document_date    date,
    created_by       uuid references users (id),
    created_at       timestamptz  not null,
    -- Pierwsza zmiana ceny w tej dostawie: niezmienione pozycje znikają z tabeli 2 h później.
    first_change_at  timestamptz
);
create unique index produce_batches_base on produce_batches (base_delivery_id) where base_delivery_id is not null;
create unique index produce_batches_export on produce_batches (xml_export_id) where xml_export_id is not null;
create index produce_batches_store on produce_batches (store_id, created_at desc);

create table produce_lines (
    id              uuid primary key,
    batch_id        uuid          not null references produce_batches (id),
    line_no         int           not null,
    itm8            varchar(13)   not null,
    ean             varchar(14),
    name            varchar(200)  not null,
    brand           varchar(100),
    quantity        numeric(12, 3),
    purchase_net    numeric(12, 4),
    vat_percent     numeric(5, 2),
    base_price      numeric(10, 2),                    -- cena dla klienta z dokumentu bazy (C_Publi)
    suggested_price numeric(10, 2),
    sale_price      numeric(10, 2),                    -- cena sprzedaży z kartoteki przy wczytaniu
    new_price       numeric(10, 2),
    promo           boolean       not null default false,
    changed_at      timestamptz,
    changed_by      uuid references users (id),
    price_file_id   uuid,
    macro_job_id    uuid
);
create index produce_lines_batch on produce_lines (batch_id, line_no);

-- „Wprowadź całą dostawę” z bazy: makra po kolei (ITM8, integracja, różnice, zakończenie) bez człowieka.
create table base_delivery_runs (
    id           uuid primary key,
    store_id     uuid         not null references stores (id),
    delivery_id  uuid         not null references base_deliveries (id),
    bon_number   varchar(20)  not null,
    stage        varchar(20)  not null,
    status       varchar(20)  not null,
    job_id       uuid,
    message      text,
    differences  text,                                 -- JSON różnic przy zatrzymaniu
    meat_prices  int          not null default 0,
    meat_promo   int          not null default 0,
    vegetables   int          not null default 0,
    started_by   uuid references users (id),
    started_at   timestamptz  not null,
    updated_at   timestamptz  not null,
    finished_at  timestamptz
);
create index base_delivery_runs_delivery on base_delivery_runs (delivery_id, started_at desc);
create index base_delivery_runs_job on base_delivery_runs (job_id) where job_id is not null;
