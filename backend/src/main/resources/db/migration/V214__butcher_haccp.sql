-- Karta HACCP rzeźni (moduł butcher): rejestr produkcji wędlin i rozchodu przypraw z partiami surowca, jak arkusz
-- PRODUKCJA pliku E-haccp. Osobno od kart produkcji garmażu (deliproduction).

-- Przyjęcie WZ (zakup mięsa) to też przyjęcie przypraw i daje numer partii surowca: data/numer dostawcy, a przy
-- kolejnej dostawie od tego dostawcy tego samego dnia data/numer dostawcy/numer dostawy. Przyjęcie bywa też z faktury
-- KSeF zamiast skanu WZ.
alter table meat_deliveries
    add column batch_number   varchar(40),
    add column ksef_invoice_id uuid references ksef_invoices (id);

create index meat_deliveries_batch_idx on meat_deliveries (store_id, delivery_date) where deleted_at is null;

-- Własna numeracja dostawców surowca w numerze partii (jak lista w arkuszu START: PAPAJ 1, GOBARTO 2…). Dostawca
-- bez numeru dostaje przy pierwszym przyjęciu kolejny wolny. Zmiana to znacznik na poprzednim wpisie.
create table meat_supplier_numbers (
    id          uuid primary key default gen_random_uuid(),
    store_id    uuid        not null references stores (id),
    supplier_id uuid        not null references suppliers (id),
    number      int         not null check (number between 1 and 9999),
    created_by  uuid references users (id) on delete set null,
    created_at  timestamptz not null default now(),
    deleted_by  uuid references users (id) on delete set null,
    deleted_at  timestamptz
);

create unique index meat_supplier_numbers_supplier_uq
    on meat_supplier_numbers (store_id, supplier_id) where deleted_at is null;
create unique index meat_supplier_numbers_number_uq
    on meat_supplier_numbers (store_id, number) where deleted_at is null;

-- Wyrób na formularzu karty: kod do zeskanowania (W + numer, stały) i czy stoi na formularzu.
create sequence deli_recipe_card_code_seq;
alter table deli_recipes
    add column card_code int     not null default nextval('deli_recipe_card_code_seq'),
    add column on_form   boolean not null default true;
alter sequence deli_recipe_card_code_seq owned by deli_recipes.card_code;
create unique index deli_recipes_card_code_uq on deli_recipes (card_code);

-- Karta z dnia produkcji. Usunięcie to znacznik.
create table butcher_cards (
    id              uuid primary key default gen_random_uuid(),
    store_id        uuid        not null references stores (id),
    production_date date        not null,
    created_by      uuid references users (id) on delete set null,
    created_at      timestamptz not null default now(),
    updated_by      uuid references users (id) on delete set null,
    updated_at      timestamptz not null default now(),
    deleted_by      uuid references users (id) on delete set null,
    deleted_at      timestamptz
);

create index butcher_cards_store_date_idx on butcher_cards (store_id, production_date);

-- Pozycja karty: kopia wyrobu z chwili zapisu (nazwa, numer, ilość z partii receptury, temperatury, dni z próby),
-- ilość gotowego wyrobu wpisana z formularza, numer partii wyrobu (data/numer) i termin przydatności.
create table butcher_card_lines (
    id                  uuid primary key default gen_random_uuid(),
    card_id             uuid           not null references butcher_cards (id),
    position            int            not null,
    recipe_id           uuid           not null references deli_recipes (id),
    name                varchar(200)   not null,
    source_number       int,
    product_quantity    numeric(12, 3) not null check (product_quantity > 0),
    batch_yield         numeric(12, 3),
    chamber_temperature numeric(6, 1),
    core_temperature    numeric(6, 1),
    trial_days          int,
    production_batch    varchar(40)    not null,
    expiry_date         date
);

create index butcher_card_lines_card_idx on butcher_card_lines (card_id, position);

-- Rozchód surowca i przypraw pozycji: ilość z receptury przeliczona na wyprodukowaną ilość, artykuł i numer partii
-- surowca z najnowszego przyjęcia do dnia produkcji (kopia z chwili zapisu).
create table butcher_card_items (
    id           uuid primary key default gen_random_uuid(),
    line_id      uuid           not null references butcher_card_lines (id),
    position     int            not null,
    name         varchar(200)   not null,
    meat         boolean        not null,
    quantity     numeric(14, 4) not null,
    unit         varchar(10)    not null,
    product_id   uuid references products (id),
    batch_number varchar(40)
);

create index butcher_card_items_line_idx on butcher_card_items (line_id, position);

-- Rzeźnia ma własne uprawnienie: kto dziś prowadzi karty produkcji, dostaje je na tym samym poziomie.
insert into store_role_permissions (store_role_id, category, level)
select store_role_id, 'BUTCHER_PRODUCTION', level from store_role_permissions
where category = 'DELI_PRODUCTION'
on conflict do nothing;
