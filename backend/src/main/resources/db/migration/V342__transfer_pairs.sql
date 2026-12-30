-- Każda MM ma parę w drugim sklepie albo korektę.
alter table transfer_notes
    -- „To ta MM”: kto i kiedy połączył przyjęcie bez wydania z MM drugiego sklepu (source_note_id albo source_document_id).
    add column linked_by       uuid        references users (id),
    add column linked_at       timestamptz,
    -- Sklep wskazany przy dokumencie razem z połączeniem; cofnięcie połączenia zdejmuje i jego.
    add column linked_target_id uuid       references document_transfer_targets (id),
    -- Wydanie robione do przyjęcia, które jest już w Mercalys drugiego sklepu.
    add column receipt_note_id uuid        references transfer_notes (id);

-- „Ruch wewnątrz sklepu”: MM z Mercalys bez drugiego sklepu zamyka tylko kierownik, z opisem. Wcześniejsze „nie dla sklepu”
-- bez opisu wracają na listę (znacznik, kto je odrzucił, zostaje).
alter table transfer_dismissed_documents add column description varchar(500);
update transfer_dismissed_documents set removed_at = now() where removed_at is null;
