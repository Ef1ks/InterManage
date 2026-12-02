-- Kategorie pliku obrotów z dostawcami (wspólne dla całej aplikacji, Ustawienia): nazwa kolumny z szablonu i kody
-- nomenklatury (rejon, rodzina albo podrodzina: 2, 4 albo 6 cyfr). Zakup netto linii dokumentu trafia do kategorii
-- z najdłuższym pasującym kodem. Kolumna pliku należy do kategorii po nazwie (bez względu na wielkość liter).
-- Usunięcie to znacznik.
create table supplier_turnover_categories (
    id                 uuid primary key default gen_random_uuid(),
    name               varchar(200) not null,
    nomenclature_codes text[]       not null,
    created_by         uuid references users (id) on delete set null,
    created_at         timestamptz  not null default now(),
    updated_by         uuid references users (id) on delete set null,
    updated_at         timestamptz,
    deleted_by         uuid references users (id) on delete set null,
    deleted_at         timestamptz
);

create unique index supplier_turnover_categories_name_uq on supplier_turnover_categories (lower(name))
    where deleted_at is null;
