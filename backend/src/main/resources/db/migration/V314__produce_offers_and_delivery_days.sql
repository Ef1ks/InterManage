-- Lista IMC ma obok zamówień promocyjnych stałą ofertę tygodniową (sałaty, zioła, kiełki, kwiaty): też ją pokazujemy, ale
-- nie jest promocją, więc nie podnosi prognozy. Jej okres (valid_from, valid_to) wynika z dostaw.
-- Kolumna deliveries to dni rozrzutów, czyli wysyłki z bazy; towar jest w sklepie następnego dnia.
alter table produce_leaflet_forms
    add column promotional boolean not null default true;

-- Warzywa przyjeżdżają we wtorek, czwartek i sobotę; tu są wyjątki sklepu (przed świętami bywa inaczej).
create table produce_delivery_days (
    id         uuid primary key,
    store_id   uuid        not null references stores (id),
    day        date        not null,
    delivers   boolean     not null, -- true: dodatkowa dostawa, false: stała dostawa odwołana
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null,
    deleted_by uuid references users (id) on delete set null,
    deleted_at timestamptz
);

create unique index produce_delivery_days_active on produce_delivery_days (store_id, day) where deleted_at is null;
