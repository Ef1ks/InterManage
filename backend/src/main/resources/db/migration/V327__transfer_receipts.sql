-- Przyjęcie MM z innego sklepu (transfer_notes.kind = RECEIPT): target_store_id to sklep, który towar wydał,
-- source_note_id / source_document_id to jego MM z aplikacji albo dokument z raportu (oba puste = przyjęte bez wydania).
-- Ilości są zwykłe, minus dostaje dopiero plik protokołu.
alter table transfer_notes
    -- Dokument przyjęcia z raportu ma inne ilości niż przyjęcie w aplikacji: liczą się ilości z dokumentu.
    add column document_differs boolean not null default false,
    -- Kiedy sklepy dostały powiadomienie o różnicy po tym przyjęciu albo po tej poprawce.
    add column difference_notified_at timestamptz;

create index ix_transfer_notes_target on transfer_notes (target_store_id, approved_at desc) where approved_at is not null;
create index ix_transfer_notes_source_note on transfer_notes (source_note_id) where source_note_id is not null;
create index ix_transfer_notes_source_document on transfer_notes (source_document_id)
    where source_document_id is not null;
create index ix_transfer_notes_macro on transfer_notes (macro_job_id) where macro_job_id is not null;

-- Artykuł sklepu wydającego, któremu odpowiada linia przyjęcia (w każdym sklepie ten sam towar może mieć inny ITM8).
alter table transfer_note_lines
    add column source_itm8 varchar(13),
    add column source_ean  varchar(14);

-- „Wyjaśnione”: opis różnicy między wydaniem a przyjęciem MM. note_id = MM z aplikacji albo przyjęcie bez wydania,
-- document_id = MM z raportu dokumentów. Cofnięcie = znacznik.
create table transfer_explanations (
    id           uuid primary key,
    note_id      uuid          references transfer_notes (id),
    document_id  uuid          references documents (id),
    description  varchar(500)  not null,
    created_by   uuid          not null references users (id),
    created_at   timestamptz   not null,
    removed_by   uuid          references users (id),
    removed_at   timestamptz,
    constraint ck_transfer_explanations_subject check ((note_id is null) <> (document_id is null))
);

create index ix_transfer_explanations_note on transfer_explanations (note_id) where note_id is not null;
create index ix_transfer_explanations_document on transfer_explanations (document_id) where document_id is not null;
