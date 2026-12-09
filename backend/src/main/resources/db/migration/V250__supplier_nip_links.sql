-- Zmiana NIP-u dostawcy (np. spółka cywilna -> sp. z o.o.): po imporcie listy dostawców moduł Dostawcy proponuje pary
-- o podobnej nazwie na dwóch kodach z różnymi NIP-ami, gdy stary przestał dostarczać, a nowy dostarcza. Decyzja jest
-- wspólna dla sklepów firmy (company_key jak w supplier_profiles). same_supplier = true łączy NIP-y (plik obrotów
-- z portalu liczy zakup nowego NIP-u w wierszu starego), false = to różne firmy, para nie wraca. Cofnięcie to znacznik.
create table supplier_nip_links (
    id            uuid primary key default gen_random_uuid(),
    company_key   varchar(60) not null,
    old_nip       varchar(10) not null,
    new_nip       varchar(10) not null,
    same_supplier boolean     not null,
    created_by    uuid references users (id) on delete set null,
    created_at    timestamptz not null,
    deleted_by    uuid references users (id) on delete set null,
    deleted_at    timestamptz
);

create unique index supplier_nip_links_pair_uq on supplier_nip_links (company_key, old_nip, new_nip)
    where deleted_at is null;
