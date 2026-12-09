-- Kolektory od 22:00 do 5:00 same nie łączą się z serwerem. Sklep może to wyłączyć na kilka nocy (np. inwentura),
-- najpóźniej dzień wcześniej; noc z datą D to D 22:00 - D+1 5:00.
create table collector_night_sync (
    store_id    uuid        primary key references stores (id),
    first_night date        not null,
    last_night  date        not null,
    set_by      uuid        references users (id) on delete set null,
    set_at      timestamptz not null default now(),
    constraint collector_night_sync_range check (last_night >= first_night)
);
