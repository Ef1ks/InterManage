-- Zakup mięsa: jeden dokument WZ z kilku zdjęć. Pierwsza strona zostaje w meat_delivery_scans (jak dotąd), kolejne są
-- tutaj, od position = 2. AI czyta wszystkie strony razem.
create table meat_delivery_scan_pages (
    id           uuid primary key default gen_random_uuid(),
    scan_id      uuid         not null references meat_delivery_scans (id),
    position     int          not null check (position >= 2),
    file_name    varchar(255) not null,
    content_type varchar(50)  not null,
    size         bigint       not null,
    content      bytea        not null
);

create unique index meat_delivery_scan_pages_uq on meat_delivery_scan_pages (scan_id, position);

-- Liczba stron przy skanie: kolejka odczytów odświeża się co kilka sekund i nie może czytać treści stron.
alter table meat_delivery_scans
    add column page_count int not null default 1;
