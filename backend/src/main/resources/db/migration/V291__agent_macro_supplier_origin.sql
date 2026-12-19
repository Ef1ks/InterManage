-- Makro nowych artykułów zmienia na chwilę dostawców bazy (538, 88110) z Pochodz. 1 na 2. Dopóki powrót na 1 nie jest
-- potwierdzony (koniec makra, makro przywracające albo osoba), żadne inne makro sklepu nie rusza.
alter table agent_macro_jobs
    add column origin_changed_at timestamptz,
    add column origin_restored_at timestamptz,
    add column origin_restored_by uuid references users (id);

create index ix_agent_macro_jobs_origin on agent_macro_jobs (store_id)
    where origin_changed_at is not null and origin_restored_at is null;
