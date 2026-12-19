-- Naprawa karty artykułu z asystenta AI („czyta się na sztuki zamiast na kg”): jednostka miary, Przejście na kasy
-- i kod VAT. Jedno „Tak” = jedno makro (macro_job_id) na wszystkie artykuły; failure: makro nie ruszyło. Co makro
-- ustawiło przy artykule, wynika z podsumowania makra. Anulowanie to znacznik.
create table sale_fixes (
    id           uuid primary key,
    store_id     uuid        not null references stores (id),
    macro_job_id uuid references agent_macro_jobs (id),
    failure      varchar(500),
    created_by   uuid        not null references users (id),
    created_at   timestamptz not null,
    cancelled_by uuid references users (id),
    cancelled_at timestamptz
);

create index ix_sale_fixes_store on sale_fixes (store_id, created_at desc);
create index ix_sale_fixes_macro_job on sale_fixes (macro_job_id);

-- unit_code, net_content: jednostka z wagą do wpisania, gdy na karcie jest inna (puste = bez sprawdzania).
-- till_code: Przejście na kasy do wpisania, gdy na karcie nie ma żadnego z till_allowed (po przecinku).
-- vat_code: stawka, gdy karta ma VAT 0 (pusta = nieznana). unblock: wolno zmienić przejście 1 (blokada).
create table sale_fix_lines (
    id           uuid primary key,
    sale_fix_id  uuid         not null references sale_fixes (id),
    position     integer      not null,
    proposal_id  uuid,
    itm8         varchar(13)  not null,
    ean          varchar(14)  not null,
    name         varchar(255),
    weighed      boolean      not null,
    unit_code    smallint,
    net_content  numeric(12, 3),
    till_code    smallint     not null,
    till_allowed varchar(10)  not null,
    vat_code     smallint,
    unblock      boolean      not null
);

create index ix_sale_fix_lines_fix on sale_fix_lines (sale_fix_id, position);
create index ix_sale_fix_lines_proposal on sale_fix_lines (proposal_id);

-- sale_fix_proposals: propozycje naprawy karty przy odpowiedzi asystenta (JSON).
alter table assistant_messages
    add column sale_fix_proposals text;
