-- Raporty z programu kasowego Market 3.0, pobierane makrem na komputerze sklepu: sprzedaż w podziale na godziny
-- (raport 521, co godzinę) i zmiany cen na kasie (raport 517, rano za poprzedni dzień). Zawsze jeden dzień naraz.

-- Logowanie sklepu do Marketu, hasło zaszyfrowane SecretCipher. Jeden wiersz na sklep.
create table market_accounts (
    store_id       uuid primary key references stores (id),
    login          varchar(100) not null,
    password       text         not null,
    failures       integer      not null default 0, -- nieudane makra z rzędu bez żadnego raportu
    failed_on      date,                            -- dzień ostatniego z nich (po kilku automat czeka do jutra)
    last_import_at timestamptz,
    updated_by     uuid references users (id) on delete set null,
    updated_at     timestamptz  not null default now()
);

-- Raport za jeden dzień: do pobrania (imported_at albo complete puste) albo pobrany. complete = pobrany po końcu dnia.
create table market_report_days (
    id           uuid primary key,
    store_id     uuid        not null references stores (id),
    report       varchar(20) not null, -- HOURLY_SALES, PRICE_CHANGES
    day          date        not null,
    requested_at timestamptz not null default now(),
    requested_by uuid references users (id) on delete set null, -- puste: automat
    job_id       uuid references agent_macro_jobs (id) on delete set null, -- makro, które go teraz pobiera
    attempts     integer     not null default 0,
    last_error   text,
    imported_at  timestamptz,
    complete     boolean     not null default false,
    row_count    integer     not null default 0,
    constraint market_report_days_uq unique (store_id, report, day)
);

create index market_report_days_waiting on market_report_days (store_id, day desc) where not complete;
create index market_report_days_job on market_report_days (job_id) where job_id is not null;

create table market_hours (
    id        uuid primary key,
    store_id  uuid           not null references stores (id),
    day       date           not null,
    hour      smallint       not null, -- 13 = od 13:00 do 14:00
    customers integer        not null,
    gross     numeric(12, 2) not null,
    constraint market_hours_uq unique (store_id, day, hour)
);

-- Zmiany cen na kasie poza promocjami (metoda ZC i inne): każda sztuka z paragonu to osobny wiersz, powtórzone są prawdziwe.
create table market_price_changes (
    id             uuid primary key,
    store_id       uuid           not null references stores (id),
    day            date           not null,
    sold_at        timestamp      not null, -- czas sklepu
    till           varchar(10)    not null,
    receipt        varchar(20)    not null,
    cashier_number varchar(20)    not null,
    cashier_name   varchar(200)   not null,
    ean            varchar(20)    not null,
    name           varchar(200)   not null,
    quantity       numeric(12, 3) not null,
    price_before   numeric(12, 2) not null,
    price_after    numeric(12, 2) not null,
    value          numeric(12, 2) not null, -- (po - przed) razy ilość
    method         varchar(20)    not null
);

create index market_price_changes_day on market_price_changes (store_id, day);

-- Promocje naliczone przez kasę (metoda PRO), tylko suma na artykuł i dzień.
create table market_promo_sales (
    id       uuid primary key,
    store_id uuid           not null references stores (id),
    day      date           not null,
    ean      varchar(20)    not null,
    name     varchar(200)   not null,
    changes  integer        not null,
    quantity numeric(14, 3) not null,
    value    numeric(14, 2) not null,
    constraint market_promo_sales_uq unique (store_id, day, ean)
);
