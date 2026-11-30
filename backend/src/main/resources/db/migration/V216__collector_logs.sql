-- Dziennik kolektora (dziennik.txt z urządzenia) wysłany z Menu → Wyślij dziennik, żeby sprawdzić problem zdalnie.
-- Każda wysyłka to nowy wiersz (historia), treść tekstem, bo dziennik ma najwyżej ok. 64 kB.
create table collector_logs (
    id              uuid primary key,
    store_id        uuid        not null references stores (id),
    collector_id    uuid        not null references store_collectors (id),
    program_version varchar(50),
    content         text        not null,
    size_bytes      integer     not null,
    uploaded_at     timestamptz not null
);

create index collector_logs_collector on collector_logs (collector_id, uploaded_at desc);
