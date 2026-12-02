-- Zwrot do dostawcy z kilkoma korektami z KSeF: dostawca potrafi rozliczyć jeden zwrot kilkoma fakturami
-- korygującymi, tak jak kilkoma bonami korekt. Korekta z KSeF przechodzi z kolumny zwrotu do osobnej tabeli.
create table supplier_return_invoices (
    id         uuid primary key,
    return_id  uuid        not null references supplier_returns (id),
    invoice_id uuid        not null references ksef_invoices (id),
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null,
    constraint supplier_return_invoices_unique unique (return_id, invoice_id)
);

create index supplier_return_invoices_invoice on supplier_return_invoices (invoice_id);

insert into supplier_return_invoices (id, return_id, invoice_id, created_at)
select gen_random_uuid(), id, ksef_invoice_id, updated_at
from supplier_returns where ksef_invoice_id is not null;

alter table supplier_returns drop column ksef_invoice_id;
