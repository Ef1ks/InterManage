-- MM, które są już w Mercalys: potwierdzone bez makra, wystawione poza aplikacją albo sprzed kontroli ilości.
alter table transfer_notes
    -- „Wprowadzone ręcznie”: kto i kiedy potwierdził, że MM jest w Mercalys bez makra.
    add column entered_by        uuid         references users (id),
    add column entered_at        timestamptz,
    -- Opis przy zaległej MM zamkniętej bez dokumentu.
    add column entered_note      varchar(500),
    -- Dokument wskazała osoba (document_id), a nie raport dokumentów.
    add column document_chosen   boolean      not null default false;

-- Od tego dnia obowiązuje liczenie; wcześniejsze nieprzyjęte MM są zaległe. Jeden wiersz, data wdrożenia.
create table transfer_control_start (
    started_on date primary key
);
insert into transfer_control_start (started_on) values ((now() at time zone 'Europe/Warsaw')::date);

-- „To nie jest MM dla sklepu”: dokument wystawiony w Mercalys, którego nie trzeba nikomu wskazywać. Cofnięcie to znacznik.
create table transfer_dismissed_documents (
    id           uuid primary key,
    document_id  uuid         not null references documents (id),
    created_by   uuid         not null references users (id),
    created_at   timestamptz  not null,
    removed_by   uuid         references users (id),
    removed_at   timestamptz
);

create unique index ux_transfer_dismissed_documents on transfer_dismissed_documents (document_id) where removed_at is null;
