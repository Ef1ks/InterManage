-- MM między sklepami z kontrolą ilości: magazynier przelicza towar bez podglądu wydanych ilości (counted_*), biuro
-- przyjmuje MM na komputerze, a sklep wydający dostaje różnice do wprowadzenia u siebie.
alter table transfer_notes
    -- Kto i kiedy przeliczył towar (tylko RECEIPT). Przyjęcie bez tego nie wejdzie do Mercalys.
    add column counted_by  uuid        references users (id),
    add column counted_at  timestamptz,
    -- Ponowne przeliczenie po sporze: ilości linii to zmiany ze znakiem wobec wcześniejszego przyjęcia.
    add column recount     boolean     not null default false,
    -- MM wysłana z kolektora: nazwa kolektora zamiast osoby.
    add column device_name varchar(100),
    alter column created_by drop not null;

create index ix_transfer_notes_counted on transfer_notes (store_id) where counted_at is not null and approved_at is null;

alter table transfer_note_lines
    add column brand            varchar(100),
    -- Ile policzył magazynier; quantity to ilość po ewentualnej poprawce na komputerze.
    add column counted_quantity numeric(10, 3),
    add column count_note       varchar(300),
    add column changed_by       uuid         references users (id),
    add column changed_at       timestamptz;

-- „Nie zgadzam się”: sklep prosi o ponowne przeliczenie MM z różnicą. note_id = MM z aplikacji, document_id = MM z
-- raportu dokumentów. outcome: CONFIRMED (ilość ta sama) albo CORRECTED (powstała poprawka przyjęcia).
create table transfer_disputes (
    id           uuid primary key,
    note_id      uuid          references transfer_notes (id),
    document_id  uuid          references documents (id),
    store_id     uuid          not null references stores (id),
    description  varchar(500)  not null,
    created_by   uuid          not null references users (id),
    created_at   timestamptz   not null,
    outcome      varchar(20),
    resolved_by  uuid          references users (id),
    resolved_at  timestamptz,
    constraint ck_transfer_disputes_subject check ((note_id is null) <> (document_id is null))
);

create index ix_transfer_disputes_note on transfer_disputes (note_id) where note_id is not null;
create index ix_transfer_disputes_document on transfer_disputes (document_id) where document_id is not null;
create unique index ux_transfer_disputes_open on transfer_disputes (coalesce(note_id, document_id)) where resolved_at is null;

-- Wysłane przypomnienia o czekających MM, żeby każde poszło raz. stage: COUNT, ENTER, DIFFERENCE.
create table transfer_reminders (
    id          uuid primary key,
    subject_id  uuid          not null,
    stage       varchar(20)   not null,
    -- Od kiedy MM jest na tym etapie: po powrocie na etap przypomnienia liczą się od nowa.
    since       timestamptz   not null,
    hours       integer       not null,
    sent_at     timestamptz   not null,
    constraint ux_transfer_reminders unique (subject_id, stage, since, hours)
);

-- Nowe uprawnienie „MM między sklepami”: kto dziś robi albo przyjmuje MM, dalej może to robić (EDIT); kto przyjmuje
-- dostawy albo ogląda Dokumenty, liczy towar (VIEW).
insert into store_role_permissions (store_role_id, category, level)
select distinct store_role_id, 'TRANSFERS', 'EDIT' from store_role_permissions
where category = 'DATA_ENTRY' or (category in ('DELI_ORDERS', 'DOCUMENTS') and level = 'EDIT')
on conflict do nothing;

insert into store_role_permissions (store_role_id, category, level)
select distinct p.store_role_id, 'TRANSFERS', 'VIEW' from store_role_permissions p
where p.category in ('DELIVERY_INTAKE', 'DOCUMENTS')
  and not exists (select 1 from store_role_permissions o
                  where o.store_role_id = p.store_role_id and o.category = 'TRANSFERS')
on conflict do nothing;
