-- Ikona pozycji „Do pobrania” (PNG, JPEG, WebP albo ICO, do 1 MB), wgrywa właściciel. Jak pliki: nowa ikona daje
-- poprzedniej znacznik zastąpienia, a usunięcie to znacznik, który da się cofnąć; obowiązuje najwyżej jedna.
create table download_icons (
    id           uuid primary key,
    download_id  uuid        not null references downloads (id),
    content_type varchar(40) not null,
    content      bytea       not null,
    created_by   uuid references users (id),
    created_at   timestamptz not null,
    replaced_at  timestamptz,
    removed_by   uuid references users (id),
    removed_at   timestamptz
);

create index download_icons_download_idx on download_icons (download_id);
create unique index download_icons_current_uq on download_icons (download_id) where replaced_at is null;
