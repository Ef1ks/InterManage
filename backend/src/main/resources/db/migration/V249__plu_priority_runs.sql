-- PLU na kodzie priorytetowym (rejony 32 i 33): zlecone przeniesienie albo założenie kodu PLU na EAN-ie priorytetowym
-- w Mercalys (makro albo ręcznie). Wpis mówi tylko, że to zlecono: wynik widać w następnym raporcie kartoteki
-- (artykuł z PLU znika z listy, bez PLU wraca jako niezrobiony).
create table plu_priority_runs (
    id         uuid primary key default gen_random_uuid(),
    store_id   uuid        not null references stores (id),
    itm8       varchar(13) not null,
    -- EAN priorytetowy z kartoteki w chwili zlecenia.
    ean        varchar(14),
    -- MACRO makro zlecone przez osobę, MANUAL oznaczone ręcznie, AGENT automat po aktualizacji danych.
    source     varchar(10) not null,
    job_id     uuid references agent_macro_jobs (id),
    -- Dlaczego makro pominęło artykuł.
    failure    varchar(300),
    created_by uuid references users (id),
    created_at timestamptz not null,
    deleted_by uuid references users (id),
    deleted_at timestamptz
);

create index plu_priority_runs_store_idx on plu_priority_runs (store_id, itm8, created_at desc) where deleted_at is null;
create index plu_priority_runs_job_idx on plu_priority_runs (job_id) where job_id is not null;
