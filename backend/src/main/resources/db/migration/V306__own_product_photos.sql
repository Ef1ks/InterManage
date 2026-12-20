-- Własne zdjęcia produktów (telefon, strona). Plik leży w R2 (storage_key), w bazie tylko bez połączenia z R2.
-- Zdjęcie należy do kodu EAN i widzą je wszystkie sklepy; kody sklepowe i wagowe (2…, krótkie) znaczą co innego
-- w każdym sklepie, więc mają store_id. Zastąpione i usunięte dostają znacznik, można je przywrócić.
create table own_product_photos (
    id            uuid          primary key,
    code          varchar(14)   not null,
    store_id      uuid          references stores (id),
    file_name     varchar(255)  not null,
    content_type  varchar(40)   not null,
    size_bytes    integer       not null,
    storage_key   varchar(200),
    content       bytea,
    created_at    timestamptz   not null,
    created_by    uuid          not null references users (id),
    removed_at    timestamptz,
    removed_by    uuid          references users (id),
    constraint own_product_photos_file_ck check (content is not null or storage_key is not null)
);

create unique index own_product_photos_current_uq on own_product_photos (code, store_id) nulls not distinct
    where removed_at is null;
