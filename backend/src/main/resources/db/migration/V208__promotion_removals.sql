-- Kończące się promocje: pracownik oznacza w telefonie, że zdjął oznaczenia promocji artykułu z sali (cenówki,
-- nadstawki). Wpis dotyczy artykułu i dnia końca promocji, więc kolejna promocja tego artykułu jest osobno.
-- Cofnięcie to znacznik; ponowne oznaczenie to nowy wpis.
create table promotion_removals (
    id           uuid primary key,
    store_id     uuid        not null references stores (id),
    itm8         varchar(13) not null,
    end_date     date        not null,
    removed_by   uuid references users (id) on delete set null,
    removed_at   timestamptz not null,
    cancelled_by uuid references users (id) on delete set null,
    cancelled_at timestamptz
);

create unique index promotion_removals_uq on promotion_removals (store_id, itm8, end_date)
    where cancelled_at is null;
