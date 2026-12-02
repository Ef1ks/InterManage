-- Zwrot do dostawcy z kilkoma bonami: towar ze zwrotu często przyjechał kilkoma dostawami (po artykule na bonie), a
-- dostawca potrafi rozliczyć go kilkoma korektami. Bony dostawy (PZ) i bony korekt (WZ, PK) przechodzą z kolumn
-- zwrotu do osobnej tabeli; korekta z KSeF zostaje jedna.
create table supplier_return_documents (
    id          uuid primary key,
    return_id   uuid        not null references supplier_returns (id),
    document_id uuid        not null references documents (id),
    role        varchar(20) not null check (role in ('DELIVERY', 'CORRECTION')),
    created_by  uuid references users (id) on delete set null,
    created_at  timestamptz not null,
    constraint supplier_return_documents_unique unique (return_id, document_id)
);

create index supplier_return_documents_document on supplier_return_documents (document_id);

insert into supplier_return_documents (id, return_id, document_id, role, created_at)
select gen_random_uuid(), id, delivery_document_id, 'DELIVERY', updated_at
from supplier_returns where delivery_document_id is not null;

insert into supplier_return_documents (id, return_id, document_id, role, created_at)
select gen_random_uuid(), id, correction_document_id, 'CORRECTION', updated_at
from supplier_returns where correction_document_id is not null;

alter table supplier_returns drop column delivery_document_id, drop column correction_document_id;
