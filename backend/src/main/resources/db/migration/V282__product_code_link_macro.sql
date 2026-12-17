-- Makro dopięcia kodu w Mercalys (CODE_LINK): zlecenie idzie na komputer sklepu od razu po „Tak” w czacie.
-- Kod towaru bez kaucji dopięty do artykułu z kaucją dostaje pustą kaucję, a nie kaucję z kodu priorytetowego.
alter table product_code_links add column no_deposit boolean not null default false;
-- Makro, które teraz dopina kod (puste, gdy żadne).
alter table product_code_links add column job_id uuid;
-- Powód, dla którego makro kodu nie dopięło (pozycja pominięta, makro przerwane); czyści go ponowienie.
alter table product_code_links add column failure text;
-- Karta artykułu w Mercalys była pusta (artykułu nie ma w programie sklepu): zakłada go plik CADBEZP na dostawcę 539
-- z cenami od pracownika (file_item_id = plik w kolejce plików), a po jego wczytaniu makro dopina kod jeszcze raz.
alter table product_code_links add column no_article_at timestamptz;
alter table product_code_links add column file_item_id uuid references store_file_queue (id);
alter table product_code_links add column purchase_price numeric(12, 2);
alter table product_code_links add column sale_price numeric(12, 2);

create index ix_product_code_links_job on product_code_links (job_id) where job_id is not null;
create index ix_product_code_links_file on product_code_links (file_item_id) where file_item_id is not null;
