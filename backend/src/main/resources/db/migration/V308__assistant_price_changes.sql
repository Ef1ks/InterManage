-- Zmiana ceny z asystenta AI („zmień cenę na 5,99”): zlecenie jak promocja, ale makrem ceny zwykłej (taryfa sprzedaży
-- od dziś, bez Promo i bez daty końca). price_change: zlecenie zmiany ceny, a jego linie nie mają date_to.
alter table promotion_requests
    add column price_change boolean not null default false;

alter table promotion_request_lines
    alter column date_to drop not null;
