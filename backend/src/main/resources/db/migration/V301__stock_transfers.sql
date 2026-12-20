-- Przeniesienie stanu między artykułami z asystenta AI („przenieś 1 szt. tego na 20 szt. tamtego”): Przesunięcie stanu
-- w Mercalys, jeden artykuł na minus, drugi na plus. Jedno „Tak” = jedno makro (macro_job_id) na wszystkie pary;
-- failure: makro nie ruszyło. Anulowanie to znacznik.
create table stock_transfers (
    id           uuid primary key,
    store_id     uuid        not null references stores (id),
    macro_job_id uuid references agent_macro_jobs (id),
    failure      varchar(500),
    created_by   uuid        not null references users (id),
    created_at   timestamptz not null,
    cancelled_by uuid references users (id),
    cancelled_at timestamptz
);

create index ix_stock_transfers_store on stock_transfers (store_id, created_at desc);
create index ix_stock_transfers_macro_job on stock_transfers (macro_job_id);

-- Para artykułów. macro_position: miejsce w bieżącym makrze (puste = nie ma jej w nim), done_at: stan przeniesiony
-- (z wyniku makra przy ponowieniu albo potwierdzony przez osobę). Przeniesienia nie wolno puścić drugi raz.
create table stock_transfer_lines (
    id             uuid primary key,
    transfer_id    uuid           not null references stock_transfers (id),
    position       integer        not null,
    proposal_id    uuid,
    from_itm8      varchar(13)    not null,
    from_ean       varchar(13)    not null,
    from_name      varchar(255),
    from_quantity  numeric(12, 3) not null,
    to_itm8        varchar(13)    not null,
    to_ean         varchar(13)    not null,
    to_name        varchar(255),
    to_quantity    numeric(12, 3) not null,
    macro_position integer,
    done_at        timestamptz
);

create index ix_stock_transfer_lines_transfer on stock_transfer_lines (transfer_id, position);
create index ix_stock_transfer_lines_proposal on stock_transfer_lines (proposal_id);

-- transfer_proposals: propozycje przeniesienia stanu przy odpowiedzi asystenta (JSON).
alter table assistant_messages
    add column transfer_proposals text;
