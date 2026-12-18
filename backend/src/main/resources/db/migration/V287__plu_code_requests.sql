-- Kod PLU dla artykułu na prośbę z asystenta AI („dodaj kod PLU”). PLU powstaje na kodzie 24 artykułu (scale_ean);
-- artykuł bez kodu 24 dostaje najpierw wolny kod 24 przez makro dopięcia kodów (code_link_id), a po dopięciu makro
-- Karty PLU zakłada kod PLU wagi. Teksty Karty PLU (skład, producent, przechowywanie) z odczytu zdjęcia etykiety, już
-- oczyszczone jak w Karcie PLU ze zdjęcia; puste = pole w Mercalys bez zmian. failure: powód, dla którego zlecenie
-- stanęło (dopięcie kodu 24 albo makro nie wyszło). proposal_id: propozycja pod odpowiedzią asystenta, z której
-- powstało zlecenie. Anulowanie to znacznik.
create table plu_code_requests (
    id               uuid primary key,
    store_id         uuid         not null references stores (id),
    proposal_id      uuid,
    itm8             varchar(13)  not null,
    name             varchar(255),
    scale_ean        varchar(13)  not null,
    code_link_id     uuid references product_code_links (id),
    composition      varchar(500),
    producer         varchar(100),
    storage          varchar(100),
    shelf_life_days  integer,
    macro_job_id     uuid references agent_macro_jobs (id),
    failure          varchar(500),
    created_by       uuid         not null references users (id),
    created_at       timestamptz  not null,
    cancelled_by     uuid references users (id),
    cancelled_at     timestamptz
);

create index ix_plu_code_requests_store on plu_code_requests (store_id, created_at desc);
create index ix_plu_code_requests_macro_job on plu_code_requests (macro_job_id);
create index ix_plu_code_requests_code_link on plu_code_requests (code_link_id);
create index ix_plu_code_requests_proposal on plu_code_requests (proposal_id);

-- Propozycje założenia kodu PLU pod odpowiedzią asystenta (JSON), jak code_proposals.
alter table assistant_messages
    add column plu_proposals text;
