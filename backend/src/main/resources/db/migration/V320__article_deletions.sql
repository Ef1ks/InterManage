-- Przeniesienie stanu z asystenta: true = osoba poprosiła o wydruk, Mercalys drukuje dane transakcji, a makro zamyka PDF.
alter table stock_transfers
    add column print boolean not null default false;

-- Usunięcie artykułów z Mercalys zlecone asystentowi AI (Karta Artykułu, „Usuń”). Jedno „Tak” = jedno makro
-- (macro_job_id) na wszystkie artykuły; failure: makro nie ruszyło. Anulowanie to znacznik. W naszej kartotece artykuł
-- znika dopiero po następnym raporcie.
create table article_deletions (
    id           uuid primary key,
    store_id     uuid        not null references stores (id),
    macro_job_id uuid references agent_macro_jobs (id),
    failure      varchar(500),
    created_by   uuid        not null references users (id),
    created_at   timestamptz not null,
    cancelled_by uuid references users (id),
    cancelled_at timestamptz
);

create index ix_article_deletions_store on article_deletions (store_id, created_at desc);
create index ix_article_deletions_macro_job on article_deletions (macro_job_id);

-- macro_position: miejsce w ostatnim makrze (od 1). outcome: DELETED albo ABSENT (artykułu nie było już w Mercalys),
-- puste = nieusunięty. link_*: artykuł, do którego po usunięciu dopinają się kody link_codes (po przecinku);
-- link_itm8 to EAN przy artykule założonym po ostatnim raporcie. link_failure: dopięcie nie zostało zlecone.
create table article_deletion_lines (
    id             uuid primary key,
    deletion_id    uuid         not null references article_deletions (id),
    position       integer      not null,
    proposal_id    uuid,
    itm8           varchar(13)  not null,
    ean            varchar(14)  not null,
    name           varchar(255),
    link_itm8      varchar(14),
    link_codes     text,
    link_failure   varchar(500),
    macro_position integer,
    outcome        varchar(10),
    done_at        timestamptz
);

create index ix_article_deletion_lines_deletion on article_deletion_lines (deletion_id, position);
create index ix_article_deletion_lines_proposal on article_deletion_lines (proposal_id);

-- delete_proposals: propozycje usunięcia artykułu przy odpowiedzi asystenta (JSON).
alter table assistant_messages
    add column delete_proposals text;
