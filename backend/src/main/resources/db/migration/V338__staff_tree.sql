-- Drzewo zespołu sklepu: działy w działach, stanowiska pod stanowiskami, liderzy i zastępcy działów. Działy i stanowiska
-- są wspólne dla firmy, a układ i liderzy należą do sklepu. Każda zmiana to nowy wiersz z całym układem (JSON), więc
-- poprzednie układy zostają w historii; obowiązuje ten bez replaced_at.
create table staff_trees (
    id          uuid primary key,
    store_id    uuid        not null references stores (id),
    payload     text        not null,
    created_by  uuid references users (id),
    created_at  timestamptz not null,
    replaced_at timestamptz
);

create unique index staff_trees_current_uq on staff_trees (store_id) where replaced_at is null;

-- Schemat przesłany sklepowi zaprzyjaźnionemu: nazwy działów i stanowisk z układem, bez osób. undo_payload to układ
-- odbiorcy sprzed przyjęcia i to, co przyjęcie dopisało.
create table staff_tree_offers (
    id               uuid primary key,
    from_store_id    uuid        not null references stores (id),
    to_store_id      uuid        not null references stores (id),
    payload          text        not null,
    undo_payload     text,
    accepted_tree_id uuid references staff_trees (id),
    created_at       timestamptz not null,
    created_by       uuid references users (id),
    accepted_at      timestamptz,
    accepted_by      uuid references users (id),
    rejected_at      timestamptz,
    rejected_by      uuid references users (id),
    cancelled_at     timestamptz,
    cancelled_by     uuid references users (id),
    undone_at        timestamptz,
    undone_by        uuid references users (id)
);

create index staff_tree_offers_to_idx on staff_tree_offers (to_store_id, created_at desc);
create index staff_tree_offers_from_idx on staff_tree_offers (from_store_id, created_at desc);

-- Numer służbowy pracownika (także bez konta); bez niego liczy się telefon z profilu czatu.
alter table staff_employees add column phone varchar(30);
