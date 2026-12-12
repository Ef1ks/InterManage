-- Gazetka pobrana z portalu Grupy Muszkieterów (plik „UTRZYMYWANIE CEN” wczytany przez agenta sklepu) jest nowa,
-- dopóki nie otworzy jej w Opracowaniu gazetki ktoś z DATA_ENTRY:EDIT: licznik w menu i powiadomienie na stronie.
alter table promo_leaflets
    add column from_portal boolean not null default false,
    add column seen_at     timestamptz,
    add column seen_by     uuid references users (id) on delete set null;

create index promo_leaflets_portal_unseen on promo_leaflets (store_id)
    where from_portal and seen_at is null and replaced_at is null;
