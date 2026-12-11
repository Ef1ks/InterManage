-- Sprawdzenie przez AI, czy artykuł z kartoteki znaleziony po EAN-ie z gazetki to ten sam towar co w gazetce
-- (nazwa i marka z gazetki kontra nazwa i marka z Mercalys). Wynik jest pamięcią podręczną: para EAN z gazetki
-- (bez zer wiodących) + ITM8 z tymi samymi tekstami nie idzie do modelu drugi raz, a zmiana nazwy w gazetce albo
-- w kartotece daje nowe sprawdzenie (nowy wiersz). Dane techniczne, bez znaczników usunięcia.
create table promo_leaflet_name_checks (
    id            uuid primary key,
    store_id      uuid         not null references stores (id),
    ean           varchar(20)  not null,
    itm8          varchar(13)  not null,
    leaflet_text  varchar(800) not null,
    catalog_text  varchar(800) not null,
    matches       boolean      not null,
    reason        varchar(300),
    checked_at    timestamptz  not null
);

create index promo_leaflet_name_checks_store_ean_idx on promo_leaflet_name_checks (store_id, ean);
