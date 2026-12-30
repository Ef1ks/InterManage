-- „Na kuchnię” w podglądzie dostawy: wybór człowieka dla kodu EAN u dostawcy faktury (produkt na potrzeby kuchni, nie na
-- sprzedaż, albo jednak na sprzedaż). Zmiana wyboru to nowy wiersz, poprzedni dostaje znacznik.
create table kitchen_article_choices (
    id           uuid primary key,
    store_id     uuid         not null references stores (id),
    seller_nip   varchar(10)  not null,
    ean          varchar(14)  not null,
    kitchen      boolean      not null,
    created_by   uuid         references users (id),
    created_at   timestamptz  not null,
    replaced_by  uuid         references users (id),
    replaced_at  timestamptz
);

create unique index ux_kitchen_article_choices_active on kitchen_article_choices (store_id, seller_nip, ean)
    where replaced_at is null;
