-- Zamówienie warzyw i owoców: wspólny dla wszystkich sklepów kalendarz sezonowości i propozycja zamówienia.
-- Rodzaj towaru (np. „Pomidor malinowy”) łączy artykuły różnych sklepów, krajów i kalibrów, bo ITM8 się zmieniają.
create table produce_kinds (
    id              uuid primary key,
    name            varchar(80)  not null,
    name_key        varchar(80)  not null,
    category        varchar(20)  not null,
    -- Podstawowy asortyment: w sezonie powinien być na stoisku.
    core            boolean      not null,
    -- Popyt w miesiącach od stycznia, 0-100 wobec najlepszego miesiąca; puste = jeszcze bez opisu z AI.
    month_demand    integer[],
    -- 12 znaków od stycznia: P = polski, I = z importu, - = praktycznie brak.
    month_origins   varchar(12),
    shelf_life_days integer,
    note            varchar(300),
    created_at      timestamptz  not null,
    edited_by       uuid references users (id) on delete set null,
    edited_at       timestamptz,
    deleted_by      uuid references users (id) on delete set null,
    deleted_at      timestamptz
);

create unique index produce_kinds_name_uq on produce_kinds (name_key) where deleted_at is null;

-- Nazwa artykułu z kartoteki (bez wielkości liter i polskich znaków) i jej rodzaj. Po nazwie, a nie po ITM8, bo kody
-- wracają do obiegu i w innym sklepie ten sam kod bywa innym towarem. Pusty rodzaj = to nie warzywo ani owoc.
create table produce_kind_names (
    name_key    varchar(255) primary key,
    sample_name varchar(255) not null,
    kind_id     uuid references produce_kinds (id),
    created_at  timestamptz  not null,
    edited_by   uuid references users (id) on delete set null,
    edited_at   timestamptz
);

create index produce_kind_names_kind_idx on produce_kind_names (kind_id);

-- Budowanie kalendarza przez AI (w tle, jedno naraz dla wszystkich sklepów); sklep i osoba, które je zaczęły.
create table produce_calendar_runs (
    id          uuid primary key,
    store_id    uuid         not null references stores (id),
    started_by  uuid references users (id) on delete set null,
    status      varchar(20)  not null,
    stage       varchar(20)  not null,
    done_count  integer      not null default 0,
    total_count integer      not null default 0,
    message     varchar(500),
    started_at  timestamptz  not null,
    finished_at timestamptz
);

create index produce_calendar_runs_started_idx on produce_calendar_runs (started_at desc);

-- Ustawienia zamawiania w sklepie. Stany warzyw zwykle się nie zgadzają, więc domyślnie propozycja ich nie odejmuje.
create table produce_order_settings (
    store_id   uuid primary key references stores (id),
    use_stock  boolean     not null default false,
    updated_by uuid references users (id) on delete set null,
    updated_at timestamptz not null
);
