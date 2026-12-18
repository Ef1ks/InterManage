-- Ostatni etap nowej kartoteki (stage = 'PRICES'): makro oczekujących etykiet i wysłania cen na kasy.
alter table new_articles add column prices_job_id uuid references agent_macro_jobs (id);

create index ix_new_articles_prices_job on new_articles (prices_job_id) where prices_job_id is not null;
