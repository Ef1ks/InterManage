-- Kartoteka towaru, którego nie ma w sklepie, założona z propozycji asystenta: plik nowych artykułów wczytuje makro na
-- komputerze sklepu, a po nim drugie makro ustawia na karcie kaucję albo kod PLU. Anulowanie = znacznik.
create table new_articles (
    id              uuid primary key,
    store_id        uuid           not null references stores (id),
    -- Propozycja pod odpowiedzią asystenta (assistant_messages.article_proposals).
    proposal_id     uuid,
    -- 13 cyfr, krótszy kod dopełniony zerami; towar na wagę ma wolny kod 24.
    ean             varchar(13)    not null,
    name            varchar(30)    not null,
    brand           varchar(100),
    unit            varchar(4)     not null,
    net_content     numeric(12, 3) not null,
    subfamily_code  varchar(6)     not null,
    vat_percent     numeric(5, 2)  not null,
    purchase_price  numeric(12, 4) not null,
    sale_price      numeric(12, 2) not null,
    supplier_id     uuid           not null references suppliers (id),
    deposit_code    smallint,
    -- Towar na wagę: kod PLU z sekcji wagi, format etykiety i termin spożycia w dniach.
    weighed         boolean        not null,
    plu_section     varchar(1),
    label_format    varchar(2),
    shelf_life_days integer,
    -- ARTICLE: plik czeka na wczytanie, CARD: kaucja albo PLU na karcie, DONE: gotowe.
    stage           varchar(20)    not null,
    file_item_id    uuid           references store_file_queue (id),
    card_job_id     uuid           references agent_macro_jobs (id),
    error           varchar(500),
    created_by      uuid           references users (id),
    created_at      timestamptz    not null,
    done_at         timestamptz,
    cancelled_by    uuid           references users (id),
    cancelled_at    timestamptz
);

create index ix_new_articles_store on new_articles (store_id, created_at desc) where cancelled_at is null;
create index ix_new_articles_proposal on new_articles (proposal_id) where proposal_id is not null;
create index ix_new_articles_card_job on new_articles (card_job_id) where card_job_id is not null;
-- Jeden kod zakłada naraz jedno zlecenie.
create unique index ux_new_articles_active on new_articles (store_id, ean)
    where cancelled_at is null and stage <> 'DONE';

-- Propozycje założenia kartoteki przy odpowiedzi (JSON), do zatwierdzenia w formularzu.
alter table assistant_messages add column article_proposals text;
