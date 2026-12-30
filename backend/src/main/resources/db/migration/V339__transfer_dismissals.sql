-- „Usuń z listy”: MM, której sklep przyjmujący nie musi już liczyć (np. dawno wprowadzona w Mercalys). note_id = MM z
-- aplikacji, document_id = MM z raportu dokumentów. Przywrócenie to znacznik.
create table transfer_dismissals (
    id           uuid primary key,
    note_id      uuid         references transfer_notes (id),
    document_id  uuid         references documents (id),
    created_by   uuid         not null references users (id),
    created_at   timestamptz  not null,
    removed_by   uuid         references users (id),
    removed_at   timestamptz,
    constraint ck_transfer_dismissals_subject check ((note_id is null) <> (document_id is null))
);

create unique index ux_transfer_dismissals_note on transfer_dismissals (note_id)
    where note_id is not null and removed_at is null;
create unique index ux_transfer_dismissals_document on transfer_dismissals (document_id)
    where document_id is not null and removed_at is null;
