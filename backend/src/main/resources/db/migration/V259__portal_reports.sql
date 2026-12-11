-- Raporty ze stron WWW portalu Grupy Muszkieterów (grupamuszkieterow.pl), pobierane przez agenta sklepu, bo portal
-- wpuszcza konto sklepu tylko z adresu IP sklepu: wykaz incydentów i wierność (per sklep) oraz plik „UTRZYMYWANIE
-- CEN” gazetki (jeden na całą sieć).

-- Wszystkie kolumny pliku incydentów (dotąd zapisywaliśmy część).
alter table order_incidents
    add column base_code       varchar(10),   -- Baza
    add column packaging       numeric(14, 3), -- Pakow
    add column equivalent_itm8 varchar(13),   -- ITM8 Odpowiednika (dopełniony do 13 cyfr)
    add column should_order    boolean;       -- Czy Zamawiał: TAK / NIE

-- Logowanie sklepu do portalu WWW (konto pdv_<nr>), hasło zaszyfrowane SecretCipher. Jeden wiersz na sklep.
create table portal_accounts (
    store_id   uuid primary key references stores (id),
    login      varchar(100) not null,
    password   text         not null,
    enabled    boolean      not null default true,
    updated_by uuid references users (id) on delete set null,
    updated_at timestamptz  not null default now()
);

-- Sprawdzenie portalu przez agenta sklepu: jedna strona z raportami (kind) i pobranie nowych plików.
-- WAITING od due_at, RUNNING u agenta, DONE albo FAILED z opisem. Wiersze zostają jako historia.
create table portal_tasks (
    id          uuid primary key default gen_random_uuid(),
    store_id    uuid        not null references stores (id),
    kind        varchar(30) not null, -- INCIDENTS, LOYALTY, PRICE_MAINTENANCE
    status      varchar(20) not null,
    reason      varchar(200),
    due_at      timestamptz not null,
    created_at  timestamptz not null default now(),
    agent_id    uuid references store_agents (id),
    started_at  timestamptz,
    finished_at timestamptz,
    pages       integer     not null default 0,
    files_new   integer     not null default 0,
    message     text
);

create index portal_tasks_waiting on portal_tasks (store_id, due_at) where status in ('WAITING', 'RUNNING');
create index portal_tasks_store on portal_tasks (store_id, created_at desc);

-- Plik pobrany z portalu tak, jak przyszedł (do ponownego odczytu). store_id puste = plik wspólny dla sieci
-- (utrzymywanie cen). source_key: ścieżka pliku z portalu albo jego numer; każdy pobieramy raz.
create table portal_files (
    id            uuid primary key default gen_random_uuid(),
    store_id      uuid references stores (id),
    kind          varchar(30)  not null,
    source_key    varchar(500) not null,
    file_name     varchar(300) not null,
    content       bytea        not null,
    size          integer      not null,
    task_id       uuid references portal_tasks (id),
    downloaded_at timestamptz  not null default now(),
    imported_at   timestamptz,
    import_error  text,
    constraint portal_files_uq unique nulls not distinct (kind, store_id, source_key)
);

-- Raport wierności sklepu (narastająco od początku roku): okres, format wierności, data danych FIFO i okres, który
-- sklep ma uzupełnić ze swojej sprzedaży. Ponowne wgranie tego samego okresu daje poprzedniemu replaced_at.
create table loyalty_reports (
    id               uuid primary key default gen_random_uuid(),
    store_id         uuid         not null references stores (id),
    period_from      date         not null,
    period_to        date         not null,
    loyalty_format   varchar(50),
    fifo_until       date,
    fill_from        date,
    fill_to          date,
    total_multiplier numeric(8, 4),
    file_name        varchar(300) not null,
    portal_file_id   uuid references portal_files (id),
    imported_by      uuid references users (id) on delete set null,
    imported_at      timestamptz  not null default now(),
    replaced_at      timestamptz
);

create unique index loyalty_reports_active on loyalty_reports (store_id, period_from, period_to)
    where replaced_at is null;
create index loyalty_reports_store on loyalty_reports (store_id, period_to desc) where replaced_at is null;

-- Wiersz raportu: rejon (REGION, kod np. 01 i nazwa) albo suma departamentu (DEPARTMENT). Mnożnik stoi w pliku przy
-- pierwszym rejonie departamentu (scalona komórka), tu ma go każdy wiersz grupy.
create table loyalty_report_lines (
    id            uuid primary key default gen_random_uuid(),
    report_id     uuid           not null references loyalty_reports (id),
    line_no       integer        not null,
    kind          varchar(20)    not null,
    code          varchar(40),
    name          varchar(200)   not null,
    department    varchar(200),
    base_purchase numeric(16, 2), -- Obrót z bazą w cenach zakupu (netto)
    ddd_purchase  numeric(16, 2), -- Obrót z dostawcami DDD (netto)
    fifo_sales    numeric(16, 2), -- Obrót wg FIFO do fifo_until
    fill_sales    numeric(16, 2), -- Obrót do uzupełnienia przez sklep (fill_from - fill_to)
    loyalty_index numeric(12, 6), -- Wskaźnik wierności
    multiplier    numeric(8, 4),  -- Zastosowany mnożnik
    promo_share   numeric(8, 4)   -- Udział promocji (tylko przy departamencie, który go ma)
);

create index loyalty_report_lines_report on loyalty_report_lines (report_id, line_no);
