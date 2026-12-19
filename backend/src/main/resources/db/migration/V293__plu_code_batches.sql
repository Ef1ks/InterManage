-- Kody PLU z asystenta dla kilku artykułów jednym „Tak”: wspólne dopięcie kodów 24, jedno makro Karty PLU i ceny na kasy
-- dopiero na końcu. batch_id łączy zlecenia z jednego „Tak” (makro PLU czeka, aż rozliczą się wszystkie kody 24 grupy).
-- Jedno makro robi kilka artykułów i może stanąć w połowie, więc wynik artykułu jest przy zleceniu: done_at i plu_code.
alter table plu_code_requests
    add column batch_id uuid,
    add column plu_code varchar(4),
    add column done_at  timestamptz;

update plu_code_requests set batch_id = id;

alter table plu_code_requests
    alter column batch_id set not null;

create index ix_plu_code_requests_batch on plu_code_requests (batch_id);
