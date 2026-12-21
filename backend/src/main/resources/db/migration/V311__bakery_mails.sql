-- Weryfikacja piekarni: mail do piekarni wysłany ze skrzynki ofert (ta sama, z której czytamy oferty hurtowni), żeby
-- odpowiedź wróciła na nią i była widoczna przy weryfikacji. invoice_id: faktura, której dotyczą błędy (null = mail
-- bez faktury, np. odpowiedź). in_reply_to_id: mail od piekarni, na który odpowiadamy. message_id: nagłówek
-- Message-ID wysłanego maila (wątek po stronie piekarni). Mail wysłany zostaje na zawsze, jako korespondencja.
create table bakery_mails (
    id             uuid primary key,
    store_id       uuid          not null references stores (id),
    supplier_id    uuid          not null references suppliers (id),
    check_id       uuid          not null references bakery_checks (id),
    invoice_id     uuid references ksef_invoices (id),
    from_address   varchar(320)  not null,
    to_address     varchar(320)  not null,
    subject        varchar(1000) not null,
    body           text          not null,
    message_id     varchar(998)  not null,
    in_reply_to_id uuid references inbound_mails (id),
    sent_by        uuid references users (id) on delete set null,
    sent_at        timestamptz   not null
);

create index bakery_mails_supplier_idx on bakery_mails (store_id, supplier_id, sent_at);
create index bakery_mails_check_idx on bakery_mails (check_id);

-- Faktura czeka na korektę od wysłania błędów do piekarni, aż przyjdzie korekta (wystawiona w dniu wysłania albo
-- później) albo pracownik zamknie sprawę (correction_closed_at; ponowne otwarcie czyści znacznik).
alter table bakery_check_invoices
    add column correction_requested_at timestamptz,
    add column correction_requested_by uuid references users (id) on delete set null,
    add column correction_closed_at    timestamptz,
    add column correction_closed_by    uuid references users (id) on delete set null;
