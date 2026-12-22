-- Weryfikacja piekarni: kiedy dostawca rozlicza zwrot dopisany długopisem na WZ, osobno dla każdego dnia tygodnia (data
-- WZ). days: 7 wartości od poniedziałku do niedzieli, każda CORRECTION (osobną korektą faktury), CURRENT (odlicza go
-- faktura z tym WZ albo sam WZ, bez korekty) albo NEXT (odlicza go dopiero następna faktura, np. sobota u Sofiana).
-- Bez wiersza: wszystkie dni CORRECTION. Jeden wiersz na dostawcę (dostawca należy do sklepu); zmiana nadpisuje wiersz,
-- kto i kiedy w updated_by/updated_at.
create table bakery_return_rules (
    supplier_id uuid primary key references suppliers (id),
    days        text[]      not null,
    updated_by  uuid references users (id) on delete set null,
    updated_at  timestamptz not null
);

-- Wyjątek dla jednego WZ (święta, nietypowy tydzień): CORRECTION, CURRENT albo NEXT; null = według dnia tygodnia
-- z ustawień dostawcy.
alter table bakery_wz add column return_settlement varchar(20);
