-- Protokół (likwidacje, potrzeby sklepu, reklama, darowizna, reprezentacja) zlecony asystentowi AI. Jedno „Tak” = jeden
-- plik protokołu (file_name, w folderze sklepu) i jedno makro (macro_job_id), które wprowadza go w Mercalys i drukuje.
-- failure: makro nie ruszyło. Anulowanie to znacznik. MM do innego sklepu ma własne tabele (transfer_notes).
create table store_protocols (
    id           uuid primary key,
    store_id     uuid         not null references stores (id),
    proposal_id  uuid,
    kind         varchar(20)  not null,
    copies       integer      not null,
    file_name    varchar(120) not null,
    macro_job_id uuid references agent_macro_jobs (id),
    failure      varchar(500),
    created_by   uuid         not null references users (id),
    created_at   timestamptz  not null,
    cancelled_by uuid references users (id),
    cancelled_at timestamptz
);

create index ix_store_protocols_store on store_protocols (store_id, created_at desc);
create index ix_store_protocols_proposal on store_protocols (proposal_id);

-- Ilości takie, jakie zatwierdziła osoba (mogła w propozycji wybrać inny artykuł, zmienić ilość albo usunąć pozycję).
create table store_protocol_lines (
    id          uuid primary key,
    protocol_id uuid           not null references store_protocols (id),
    position    integer        not null,
    itm8        varchar(13)    not null,
    ean         varchar(14)    not null,
    name        varchar(255),
    quantity    numeric(12, 3) not null
);

create index ix_store_protocol_lines_protocol on store_protocol_lines (protocol_id, position);

-- protocol_proposals: propozycje protokołów przy odpowiedzi asystenta (JSON). answered: z nowym rodzajem pytania lista
-- wszystkich rodzajów ledwo mieściłaby się w 100 znakach.
alter table assistant_messages
    add column protocol_proposals text,
    alter column answered type varchar(200);
