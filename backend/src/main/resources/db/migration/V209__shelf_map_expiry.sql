-- Mapa sklepu 2D i daty ważności partii (moduł shelf).
--
-- Cały moduł jest domyślnie wyłączony; włącza go i wyłącza tylko właściciel (aktywny wpis = włączony, wyłączenie to
-- znacznik). Mapa: alejki, strefy, regały z półkami i palety (jednotowarowe i dzielone) w centymetrach; produkty
-- stoją na półkach. Partie: data ważności i ilość, z dostawy z bazy (Data_DLV) albo z kolektora, każda zmiana to wpis
-- w historii ruchów (tylko dopisywany). System nigdy nie zamyka partii sam.

create table shelf_features (
    id          uuid primary key,
    store_id    uuid        not null references stores (id),
    enabled_at  timestamptz not null,
    enabled_by  uuid references users (id) on delete set null,
    disabled_at timestamptz,
    disabled_by uuid references users (id) on delete set null
);
create unique index shelf_features_active_uq on shelf_features (store_id) where disabled_at is null;

-- Domyślne dni alertu sklepu (bez wiersza: 3), nadpisywany wiersz na sklep.
create table shelf_settings (
    store_id           uuid primary key references stores (id),
    default_alert_days integer     not null check (default_alert_days between 0 and 365),
    updated_at         timestamptz not null,
    updated_by         uuid references users (id) on delete set null
);

create table shelf_map_elements (
    id          uuid primary key,
    store_id    uuid         not null references stores (id),
    kind        varchar(20)  not null check (kind in ('AISLE', 'ZONE', 'RACK', 'PALLET', 'SPLIT_PALLET')),
    name        varchar(60)  not null,
    x           integer      not null,
    y           integer      not null,
    length      integer      not null check (length between 10 and 100000),
    width       integer      not null check (width between 10 and 100000),
    rotation    integer      not null default 0 check (rotation between 0 and 359),
    shelf_count integer      not null default 0 check (shelf_count between 0 and 30),
    color       varchar(7),
    -- Alejka, w której stoi regał albo paleta (kolejność obchodu), i odcinek tej alejki.
    aisle_id    uuid references shelf_map_elements (id),
    segment_id  uuid,
    route_order integer      not null default 0,
    created_at  timestamptz  not null,
    created_by  uuid references users (id) on delete set null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    deleted_by  uuid references users (id) on delete set null
);
create index shelf_map_elements_store_idx on shelf_map_elements (store_id) where deleted_at is null;

-- Odcinki długiej alejki (np. „Alejka 3 – Mlekpol”): ręcznie zaznaczone regały i palety alejki.
create table shelf_aisle_segments (
    id          uuid primary key,
    store_id    uuid        not null references stores (id),
    aisle_id    uuid        not null references shelf_map_elements (id),
    name        varchar(60) not null,
    position    integer     not null,
    created_at  timestamptz not null,
    deleted_at  timestamptz,
    deleted_by  uuid references users (id) on delete set null
);
alter table shelf_map_elements
    add constraint shelf_map_elements_segment_fk foreign key (segment_id) references shelf_aisle_segments (id);

-- Półki regału albo części palety: numer od 1, powstają z liczby półek elementu.
create table shelf_shelves (
    id          uuid primary key,
    element_id  uuid        not null references shelf_map_elements (id),
    position    integer     not null check (position >= 1),
    created_at  timestamptz not null,
    deleted_at  timestamptz
);
create unique index shelf_shelves_uq on shelf_shelves (element_id, position) where deleted_at is null;

-- Produkt na półce; usunięcie i przeniesienie to znacznik (przeniesienie zakłada nowy wpis na innej półce).
create table shelf_products (
    id             uuid primary key,
    store_id       uuid        not null references stores (id),
    shelf_id       uuid        not null references shelf_shelves (id),
    itm8           varchar(13) not null,
    added_at       timestamptz not null,
    added_by       uuid references users (id) on delete set null,
    removed_at     timestamptz,
    removed_by     uuid references users (id) on delete set null,
    removal_reason varchar(10) check (removal_reason in ('REMOVED', 'MOVED'))
);
create unique index shelf_products_uq on shelf_products (shelf_id, itm8) where removed_at is null;
create index shelf_products_store_itm8_idx on shelf_products (store_id, itm8) where removed_at is null;

-- Dni alertu przed końcem terminu: wyjątek dla rejonu, rodziny, podrodziny (kod 2/4/6 cyfr) albo artykułu (ITM8);
-- obowiązuje najbardziej szczegółowy. ask_legacy: przy wykładaniu kolektor pyta o stare sztuki na półce.
create table shelf_alert_rules (
    id         uuid primary key,
    store_id   uuid        not null references stores (id),
    code       varchar(6),
    itm8       varchar(13),
    alert_days integer     not null check (alert_days between 0 and 365),
    ask_legacy boolean     not null default false,
    created_at timestamptz not null,
    created_by uuid references users (id) on delete set null,
    deleted_at timestamptz,
    deleted_by uuid references users (id) on delete set null,
    check ((code is null) <> (itm8 is null))
);
create unique index shelf_alert_rules_code_uq on shelf_alert_rules (store_id, code)
    where deleted_at is null and code is not null;
create unique index shelf_alert_rules_itm8_uq on shelf_alert_rules (store_id, itm8)
    where deleted_at is null and itm8 is not null;

create table product_batches (
    id                  uuid primary key,
    store_id            uuid           not null references stores (id),
    itm8                varchar(13)    not null,
    product_id          uuid references products (id),
    expiry_date         date           not null,
    initial_qty         numeric(12, 3) not null check (initial_qty >= 0),
    legacy_qty_reported numeric(12, 3) check (legacy_qty_reported >= 0),
    -- Ilość po korektach (początkowa + ruchy), do wyliczenia wskaźnika.
    current_qty         numeric(12, 3) not null,
    status              varchar(15)    not null
        check (status in ('ACTIVE', 'DISCOUNTED', 'DEPLETED', 'EXPIRED', 'WRITTEN_OFF')),
    source              varchar(15)    not null check (source in ('BASE_DELIVERY', 'COLLECTOR', 'WEB')),
    -- Dostawa z bazy: bon + ITM8 + data, żeby ponowne wgranie bonu nie dublowało partii.
    source_key          varchar(80),
    base_delivery_id    uuid,
    -- Dzień, od którego liczy się sprzedaż partii (dzień dostawy albo wyłożenia).
    sales_from          date           not null,
    confirmed_at        timestamptz,
    created_at          timestamptz    not null,
    created_by          uuid references users (id) on delete set null,
    updated_at          timestamptz    not null
);
create unique index product_batches_source_uq on product_batches (store_id, source_key) where source_key is not null;
create index product_batches_open_idx on product_batches (store_id, itm8, expiry_date)
    where status in ('ACTIVE', 'DISCOUNTED');

create table batch_movements (
    id            uuid primary key,
    batch_id      uuid           not null references product_batches (id),
    delta_qty     numeric(12, 3) not null,
    reason        varchar(20)    not null check (reason in ('DELIVERY', 'MANUAL_AUDIT', 'DISCOUNT_APPLIED', 'WASTE',
                                                            'CLOSED_EMPTY', 'CONFIRMED', 'REVERTED')),
    status_before varchar(15),
    status_after  varchar(15)    not null,
    -- Spis ilości liczy sprzedaż od nowa; cofnięcie ruchu oddaje poprzedni dzień.
    sales_from_before date,
    expiry_before date,
    -- Ruch cofnięty (REVERTED wskazuje cofany ruch).
    reverted_id   uuid references batch_movements (id),
    note          varchar(200),
    user_id       uuid references users (id) on delete set null,
    collector_id  uuid references store_collectors (id) on delete set null,
    -- Identyfikator akcji z kolektora: powtórzona wysyłka (urwane potwierdzenie) jest pomijana.
    client_id     uuid,
    created_at    timestamptz    not null
);
create index batch_movements_batch_idx on batch_movements (batch_id, created_at);
create unique index batch_movements_client_uq on batch_movements (client_id) where client_id is not null;

-- Obchód: alejki i odcinki w kolejności, wysłane z przeglądarki na kolektor. Listę partii kolektor dostaje przy
-- pobraniu (świeżą), a osoba, która wysłała obchód, jest autorem ruchów z kolektora.
create table shelf_rounds (
    id            uuid primary key,
    store_id      uuid        not null references stores (id),
    collector_id  uuid        not null references store_collectors (id),
    name          varchar(120) not null,
    created_at    timestamptz not null,
    created_by    uuid references users (id) on delete set null,
    downloaded_at timestamptz,
    finished_at   timestamptz,
    cancelled_at  timestamptz,
    cancelled_by  uuid references users (id) on delete set null
);
create index shelf_rounds_collector_idx on shelf_rounds (collector_id) where cancelled_at is null;

create table shelf_round_parts (
    round_id   uuid    not null references shelf_rounds (id),
    position   integer not null,
    aisle_id   uuid    not null references shelf_map_elements (id),
    segment_id uuid references shelf_aisle_segments (id),
    primary key (round_id, position)
);

-- Pracę na mapie i datach ważności domyślnie dostają rangi kierownicze (EDIT) i pracownicy (VIEW); nowe sklepy
-- dostają je ze StoreRoleDefaults.
insert into store_role_permissions (store_role_id, category, level)
select id, 'SHELF_MAP', 'EDIT' from store_roles
where role_key in ('DIRECTOR', 'MANAGER', 'DEPUTY_MANAGER') and deleted_at is null
on conflict do nothing;
insert into store_role_permissions (store_role_id, category, level)
select id, 'SHELF_MAP', 'VIEW' from store_roles
where role_key in ('DEPARTMENT_LEADER', 'EMPLOYEE') and deleted_at is null
on conflict do nothing;
