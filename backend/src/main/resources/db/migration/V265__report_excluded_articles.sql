-- Artykuły zdjęte z raportu stanów: w Ujemnych stanach „zrobione” albo „nie poprawiamy”, w Raporcie zerówek
-- „zablokowane” (nie mają do niego trafiać). Lista osobna dla raportu, artykuł należy do sklepu. Zdjęcie znacznika to
-- znacznik (artykuł wraca do raportu), ponowne oznaczenie to nowy wpis.
create table report_excluded_articles (
    id          uuid primary key,
    product_id  uuid        not null references products (id),
    report      varchar(20) not null,
    reason      varchar(20) not null,
    excluded_by uuid references users (id) on delete set null,
    excluded_at timestamptz not null,
    removed_by  uuid references users (id) on delete set null,
    removed_at  timestamptz
);

create unique index report_excluded_articles_uq on report_excluded_articles (product_id, report)
    where removed_at is null;
