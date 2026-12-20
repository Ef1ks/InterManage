-- Zdjęcia produktów z zapasowych źródeł (Open Food Facts) dla kodów, których nie ma portal. Trzymamy tylko adresy
-- zdjęć, nie pliki. Osobno od product_photos, bo odświeżanie portalu zapisuje tam cały wiersz.
create table external_product_photos (
    code           varchar(14)   not null,
    source         varchar(20)   not null,
    url            varchar(500),
    thumbnail_url  varchar(500),
    checked_at     timestamptz   not null,
    primary key (code, source)
);
