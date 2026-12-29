-- Ilość zmieniona ręcznie na stronie inwentaryzacji (w Mercalys poprawia ją człowiek). Zapisana jako zmiana, a nie
-- ilość końcowa: lista wgrana później dolicza się do niej tak samo jak w Mercalys. Cofnięcie to znacznik.
create table store_inventory_corrections (
    id              uuid primary key,
    inventory_id    uuid          not null references store_inventories (id),
    -- ITM8, a bez niego EAN bez zer wiodących, jak w porównaniu ze stanem.
    code            varchar(14)   not null,
    itm8            varchar(13),
    ean             varchar(14),
    name            varchar(255),
    -- Puste: artykuł nie był policzony.
    quantity_before numeric(14, 3),
    quantity_after  numeric(14, 3) not null,
    change          numeric(14, 3) not null,
    created_by      uuid          not null references users (id),
    created_at      timestamptz   not null,
    deleted_by      uuid          references users (id),
    deleted_at      timestamptz
);

create index store_inventory_corrections_inventory on store_inventory_corrections (inventory_id, code)
    where deleted_at is null;
