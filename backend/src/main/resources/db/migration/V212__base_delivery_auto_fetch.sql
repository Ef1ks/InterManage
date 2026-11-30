-- Bony z bazy pobierane w tle z portalu Grupy Muszkieterów. Bon pobrany automatycznie czeka na pracownika,
-- dopóki ktoś go nie wczyta do tabeli (opened_at).
alter table base_deliveries add column auto_fetched boolean not null default false;
alter table base_deliveries add column opened_at timestamptz;
alter table base_deliveries add column opened_by uuid references users (id) on delete set null;

-- Każdy bon z portalu, który zadanie w tle próbowało pobrać: pobrany raz nie wraca (także gdy ktoś go potem
-- zastąpi plikiem), nieudany ponawia się z przerwą, najwyżej kilka razy.
create table base_delivery_portal_fetches (
    id              uuid primary key,
    store_id        uuid        not null references stores (id),
    number          varchar(40) not null,
    document_date   date,
    seen_at         timestamptz not null,
    attempts        integer     not null default 0,
    last_attempt_at timestamptz,
    last_error      varchar(1000),
    fetched_at      timestamptz,
    delivery_id     uuid references base_deliveries (id),
    constraint base_delivery_portal_fetches_uq unique (store_id, number)
);

-- Bony pobrane automatycznie, których nikt jeszcze nie wczytał (baner i licznik na stronie dostawy z bazy).
create index base_deliveries_unopened_idx on base_deliveries (store_id)
    where auto_fetched and opened_at is null and replaced_at is null;
