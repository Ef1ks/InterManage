-- Kody do naklejenia: regał (R + 6 cyfr) i półka (P + 6 cyfr), stałe i unikalne. Skan kodu na kolektorze otwiera
-- regał albo półkę: obchód w tym miejscu albo układanie produktów na półce.
create sequence shelf_code_seq;

alter table shelf_map_elements add column code varchar(12);
alter table shelf_shelves add column code varchar(12);

update shelf_map_elements set code = 'R' || lpad(nextval('shelf_code_seq')::text, 6, '0')
where kind in ('RACK', 'PALLET', 'SPLIT_PALLET');
update shelf_shelves set code = 'P' || lpad(nextval('shelf_code_seq')::text, 6, '0');

create unique index shelf_map_elements_code_uq on shelf_map_elements (code) where code is not null;
create unique index shelf_shelves_code_uq on shelf_shelves (code) where code is not null;

-- Akcje na półkach z kolektora (dodanie, zdjęcie, wyczyszczenie): identyfikator akcji raz, bo kolektor powtarza
-- wysyłkę po urwanym potwierdzeniu.
create table shelf_collector_actions (
    client_id    uuid primary key,
    store_id     uuid        not null references stores (id),
    collector_id uuid references store_collectors (id) on delete set null,
    action       varchar(20) not null,
    shelf_id     uuid,
    itm8         varchar(13),
    created_at   timestamptz not null
);
