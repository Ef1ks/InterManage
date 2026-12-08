-- Przyjęcie dostaw: magazynier zgłasza dostawę telefonem (zdjęcia, dostawca, rozbieżności, temperatura), druga
-- linia potwierdza ją w „Nowe dostawy”. Na razie tylko w sklepie w trybie testowym (przełącznik właściciela).

alter table stores add column test_mode boolean not null default false;

create table deliveries (
    -- Id nadaje telefon, więc ponowiona wysyłka z kolejki nie tworzy drugiej dostawy.
    id uuid primary key,
    store_id uuid not null references stores (id),
    -- DOCUMENT (dokument z dostawą) albo COURIER (paczka bez dokumentu).
    kind varchar(20) not null,
    supplier_id uuid references suppliers (id),
    -- Dostawca spoza listy wpisany na telefonie (albo nazwa odczytana z dokumentu).
    supplier_name varchar(200),
    supplier_nip varchar(10),
    -- Czy dostawcę wskazało AI z dokumentu (a magazynier tylko go zostawił).
    supplier_recognized boolean not null default false,
    document_number varchar(100),
    document_date date,
    -- Co przyszło (kurier bez dokumentu) albo uwagi magazyniera.
    description varchar(2000),
    quantities_match boolean not null default true,
    discrepancy_note varchar(2000),
    -- CORRECTION (dostawca wystawi korektę) albo REDUCED_INVOICE (faktura z mniejszą ilością).
    discrepancy_resolution varchar(20),
    chilled_temperature numeric(4, 1),
    frozen_temperature numeric(4, 1),
    -- NEW, CONFIRMED.
    status varchar(20) not null,
    confirmed_by uuid references users (id),
    confirmed_at timestamptz,
    cancelled_by uuid references users (id),
    cancelled_at timestamptz,
    created_by uuid not null references users (id),
    created_at timestamptz not null
);

create index deliveries_store_created on deliveries (store_id, created_at desc);

create table delivery_photos (
    id uuid primary key,
    store_id uuid not null references stores (id),
    -- Pusty, póki zdjęcie nie trafi do wysłanej dostawy (telefon wysyła zdjęcia przed dostawą).
    delivery_id uuid references deliveries (id),
    -- DOCUMENT, PALLET, PARCEL.
    kind varchar(20) not null,
    content_type varchar(50) not null,
    size_bytes integer not null,
    -- Prywatny bucket R2 (reguła cyklu życia usuwa pliki po 60 dniach), a bez R2 plik w bazie.
    storage_key varchar(300),
    content bytea,
    -- Odczyt dokumentu przez AI (tylko zdjęcie dokumentu).
    read_nip varchar(10),
    read_name varchar(200),
    read_document_number varchar(100),
    read_document_date date,
    expires_at timestamptz not null,
    created_by uuid not null references users (id),
    created_at timestamptz not null
);

create index delivery_photos_delivery on delivery_photos (delivery_id);
create index delivery_photos_orphans on delivery_photos (created_at) where delivery_id is null;
