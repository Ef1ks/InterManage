-- Receptury garmażu (moduł delirecipe): gotowe wyroby ze składem, na start z arkusza "PROPORCJE ASORTYMENT" pliku
-- E-haccp (wyrób = kolumna z parametrami procesu, składnik = wiersz z ilością na partię). Wyroby i składniki są
-- najpierw tylko nazwami; do artykułu z kartoteki przypina się nazwę (deli_recipe_links), więc nazwa przypięta raz
-- jest przypięta w każdym wyrobie i jako składnik, i jako wyrób.

-- Każde wgranie pliku: ile wyrobów dodało, ile pominęło (wyrób o tej nazwie już był).
create table deli_recipe_imports (
    id            uuid primary key default gen_random_uuid(),
    store_id      uuid         not null references stores (id),
    file_name     varchar(300) not null,
    created_count int          not null,
    skipped_count int          not null,
    item_count    int          not null,
    created_by    uuid references users (id) on delete set null,
    created_at    timestamptz  not null default now()
);

-- Wyrób: nazwa (name_key = wielkie litery bez polskich znaków, do łączenia z artykułem), ilość gotowego produktu
-- z partii w kg, temperatury komory i batonu, współczynnik jak w Mercalys, dni z próby i numer z arkusza.
-- Usunięcie to znacznik.
create table deli_recipes (
    id                  uuid primary key default gen_random_uuid(),
    store_id            uuid           not null references stores (id),
    name                varchar(200)   not null,
    name_key            varchar(200)   not null,
    batch_yield         numeric(12, 3),
    chamber_temperature numeric(6, 1),
    core_temperature    numeric(6, 1),
    mercalys_factor     numeric(12, 4),
    trial_days          int,
    source_number       int,
    import_id           uuid references deli_recipe_imports (id),
    created_by          uuid references users (id) on delete set null,
    created_at          timestamptz    not null default now(),
    updated_by          uuid references users (id) on delete set null,
    updated_at          timestamptz    not null default now(),
    deleted_by          uuid references users (id) on delete set null,
    deleted_at          timestamptz
);

create unique index deli_recipes_name_uq on deli_recipes (store_id, name_key) where deleted_at is null;

-- Składnik wyrobu: nazwa jak w pliku albo wpisana, ilość na partię i jednostka. Zmiana składu daje dotychczasowym
-- pozycjom znacznik removed_at i zapisuje nowe, więc wcześniejszy skład zostaje w bazie.
create table deli_recipe_items (
    id         uuid primary key default gen_random_uuid(),
    recipe_id  uuid           not null references deli_recipes (id),
    position   int            not null,
    name       varchar(200)   not null,
    name_key   varchar(200)   not null,
    quantity   numeric(12, 3) not null check (quantity > 0),
    unit       varchar(10)    not null,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz    not null default now(),
    removed_by uuid references users (id) on delete set null,
    removed_at timestamptz
);

create index deli_recipe_items_recipe_idx on deli_recipe_items (recipe_id) where removed_at is null;

-- Nazwa (wyrobu albo składnika) przypięta do artykułu sklepu: jedno aktywne przypięcie na nazwę, zmiana i odpięcie
-- to znacznik.
create table deli_recipe_links (
    id         uuid primary key default gen_random_uuid(),
    store_id   uuid         not null references stores (id),
    name_key   varchar(200) not null,
    product_id uuid         not null references products (id),
    created_by uuid references users (id) on delete set null,
    created_at timestamptz  not null default now(),
    deleted_by uuid references users (id) on delete set null,
    deleted_at timestamptz
);

create unique index deli_recipe_links_name_uq on deli_recipe_links (store_id, name_key) where deleted_at is null;
