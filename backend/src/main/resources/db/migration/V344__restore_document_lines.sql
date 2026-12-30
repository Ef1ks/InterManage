-- Oddaje dokumentom artykuły, które import zdjął, bo nie było ich w dużo późniejszym raporcie. Raporty za październik
-- i listopad 2026 z 11.12.2026 (sklep 10023) nie miały artykułów usuniętych z Mercalys, choć były na fakturach (przyjęcie
-- 1109100: 8891,90 zł zamiast 21373,90 zł). Wracają artykuły, których dziś nie ma na dokumencie: na przyjęciach
-- i korektach wszystkie (DocumentType.isPermanent: zmienia je tylko osobna korekta), na pozostałych te, które zdjął
-- raport wygenerowany ponad 7 dni po dacie dokumentu (DocumentService.LINE_REMOVAL_DAYS). Wcześniejsze zdjęcia to
-- dokumenty wygenerowane ponownie, a przenumerowane linie są na dokumencie pod nowym numerem.
-- updated_at: raport przyjęć porówna te przyjęcia z zamkniętymi okresami od nowa.
create temporary table restored_document_lines on commit drop as
select r.*
from document_lines_replaced r
    join documents d on d.id = r.document_id
    join document_imports i on i.id = r.replaced_import_id
where (d.type in ('PZ', 'PK', 'WZ', 'NB')
    or cast(i.report_generated_at as date) > cast(d.document_date as date) + 7)
  and not exists (select 1 from document_lines l where l.document_id = r.document_id and l.itm8 = r.itm8);

insert into document_lines (id, document_id, line_number, nomenclature_code, nomenclature_name, itm8, ean, name,
    brand, unit, quantity, purchase_price, sale_price_current, sale_price_document, purchase_value, sale_value_gross,
    sale_value_net, vat_rate, vat_value, margin_value, margin_percent, supplier_code, supplier_name)
select id, document_id, line_number, nomenclature_code, nomenclature_name, itm8, ean, name,
    brand, unit, quantity, purchase_price, sale_price_current, sale_price_document, purchase_value, sale_value_gross,
    sale_value_net, vat_rate, vat_value, margin_value, margin_percent, supplier_code, supplier_name
from restored_document_lines;

delete from document_lines_replaced where id in (select id from restored_document_lines);

update documents d
set line_count = s.line_count, purchase_value = s.purchase_value, sale_value_gross = s.sale_value_gross,
    supplier_code = s.supplier_code, supplier_name = s.supplier_name, updated_at = now()
from (
    select document_id, count(*) as line_count, coalesce(sum(purchase_value), 0) as purchase_value,
           coalesce(sum(sale_value_gross), 0) as sale_value_gross,
           case when count(distinct coalesce(supplier_code, '')) = 1 then min(supplier_code) end as supplier_code,
           case when count(distinct coalesce(supplier_code, '')) = 1 then min(supplier_name) end as supplier_name
    from document_lines
    where document_id in (select document_id from restored_document_lines)
    group by document_id
) s
where s.document_id = d.id;
