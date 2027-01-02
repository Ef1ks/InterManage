-- Uprawnienia po module: każda pozycja menu i każdy raport osobno. Dawna kategoria oddaje swój poziom wszystkim modułom,
-- które chroniła, więc nikt nie traci ani nie zyskuje dostępu (to samo liczy LegacyPermissions, pilnuje test).
-- manageable = moduł ma Zarządzanie (EDIT), inaczej najwyżej Użytkowanie (VIEW); from_edit = moduł był tylko dla osób
-- z edycją dawnej kategorii.
insert into store_role_permissions (store_role_id, category, level)
select p.store_role_id, m.module, case when bool_or(m.manageable and p.level = 'EDIT') then 'EDIT' else 'VIEW' end
from store_role_permissions p
join (values
    ('REPORT_PERIOD_SUMMARY', 'SALES', true, false),
    ('REPORT_PERIOD_SALES', 'SALES', true, false),
    ('REPORT_DAILY_SALES', 'SALES', false, false),
    ('REPORT_TODAY_SALES', 'SALES', false, false),
    ('REPORT_HOURLY_SALES', 'SALES', false, false),
    ('REPORT_COMPARISON', 'SALES', true, false),
    ('REPORT_DEPARTMENT_GROWTH', 'SALES', true, false),
    ('REPORT_TOP_SALES', 'SALES', true, false),
    ('REPORT_PRICE_OPPORTUNITIES', 'SALES', true, false),
    ('REPORT_TILL_PRICES', 'SALES', false, false),
    ('REPORT_RECEIPTS', 'SALES', true, false),
    ('REPORT_BASE_PURCHASES', 'SALES', true, false),
    ('REPORT_OVERPAYMENTS', 'SALES', true, false),
    ('REPORT_STORE_ARTICLES', 'SALES', true, false),
    ('REPORT_LOW_MARGINS', 'SALES', true, false),
    ('REPORT_SHELF_PRICES', 'SALES', true, false),
    ('REPORT_SUPPLIER_TURNOVER', 'SALES', true, false),
    ('REPORT_LOYALTY', 'SALES', true, false),
    ('REPORT_MISSING_ASSORTMENT', 'SALES', true, false),
    ('REPORT_CURRENT_PROMOTIONS', 'SALES', true, false),
    ('REPORT_PROMOTIONS', 'SALES', false, false),
    ('REPORT_GRATIS', 'SALES', false, false),
    ('REPORT_PROTOCOLS', 'SALES', true, false),
    ('REPORT_ZERO_STOCK', 'SALES', false, false),
    ('REPORT_SLOW_MOVING', 'SALES', true, false),
    ('REPORT_STOCK_GAPS', 'SALES', false, false),
    ('REPORT_NEGATIVE_STOCK', 'SALES', false, false),
    ('REPORT_ARTICLE_LIST', 'SALES', false, false),
    ('REPORT_COUNTER', 'SALES', true, false),
    ('REPORT_DELI_COSTS', 'SALES', true, false),
    ('BASE_DELIVERY', 'DATA_ENTRY', true, false),
    ('PRODUCE_PRICES', 'DATA_ENTRY', true, false),
    ('BAKERY_CHECK', 'DATA_ENTRY', false, false),
    ('CAD_PRIORITY', 'DATA_ENTRY', true, false),
    ('PLU_PRIORITY', 'DATA_ENTRY', true, false),
    ('SUPPLIER_RETURNS', 'DATA_ENTRY', false, false),
    ('LEAFLET', 'DATA_ENTRY', true, false),
    ('PROMO_SETUP', 'DATA_ENTRY', true, false),
    ('LEAFLET_LABELS', 'DATA_ENTRY', false, false),
    ('MEA_CODES', 'DATA_ENTRY', true, false),
    ('MEA_ONLINE', 'DATA_ENTRY', true, false),
    ('PROTOCOL_ENTRY', 'DATA_ENTRY', false, false),
    ('COLLECTOR_LISTS', 'DATA_ENTRY', false, false),
    ('COLLECTOR_INVENTORIES', 'DATA_ENTRY', false, false),
    ('COLLECTOR_ORDERS', 'DATA_ENTRY', false, false),
    ('COLLECTOR_PROMOTIONS', 'DATA_ENTRY', true, false),
    ('ARTICLE_CHANGES', 'DATA_ENTRY', false, true),
    ('LEAFLET_LABELS', 'INVENTORY', false, false),
    ('INVENTORY_COUNT', 'INVENTORY', true, false),
    ('STOCKTAKE', 'INVENTORY', true, false),
    ('COLLECTOR_DEVICES', 'INVENTORY', false, true),
    ('SMOKEHOUSE_RECIPES', 'BUTCHER_PRODUCTION', true, false),
    ('SHELF_EXPIRY', 'SHELF_MAP', false, false),
    ('SHELF_ROUNDS', 'SHELF_MAP', false, false),
    ('HIERARCHY', 'STAFF', true, false)
) as m (module, source, manageable, from_edit) on m.source = p.category
where not m.from_edit or p.level = 'EDIT'
group by p.store_role_id, m.module
on conflict do nothing;

-- „Raporty” to od teraz uprawnienie zbiorcze: wynika z dowolnego raportu i nie jest zapisywane.
delete from store_role_permissions where category = 'SALES';

-- Moduły bez ustawień mają tylko Użytkowanie.
update store_role_permissions set level = 'VIEW'
where level = 'EDIT' and category in ('DASHBOARD', 'STORE_RESULTS', 'ASSISTANT', 'STORE_LOG');

-- Nowy moduł czeka na decyzję właściciela (Ustawienia): brak wiersza = jeszcze nie ustawiony. admin_only = ma zostać
-- tylko dla Aderona.
create table permission_module_reviews (
    module     varchar(50) primary key,
    admin_only boolean     not null default false,
    decided_at timestamptz not null,
    decided_by uuid references users (id)
);

-- Dzisiejsze moduły mają już uprawnienia z dawnych kategorii.
insert into permission_module_reviews (module, decided_at)
select module, now() from unnest(array[
    'DASHBOARD', 'STORE_RESULTS', 'ASSISTANT', 'CHAT',
    'DOCUMENTS', 'ORDERS', 'DELIVERY_INTAKE', 'TRANSFERS',
    'DATA_ENTRY', 'BASE_DELIVERY', 'PRODUCE_PRICES', 'BAKERY_CHECK',
    'CAD_PRIORITY', 'PLU_PRIORITY', 'SUPPLIER_RETURNS', 'KSEF_INVOICES',
    'MEAT_PURCHASES', 'SUPPLIERS', 'SUPPLIER_OFFERS', 'LEAFLET',
    'PROMO_SETUP', 'LEAFLET_LABELS', 'MEA_CODES', 'MEA_ONLINE',
    'REPORT_PERIOD_SUMMARY', 'REPORT_PERIOD_SALES', 'REPORT_DAILY_SALES', 'REPORT_TODAY_SALES',
    'REPORT_HOURLY_SALES', 'REPORT_COMPARISON', 'REPORT_DEPARTMENT_GROWTH', 'REPORT_TOP_SALES',
    'REPORT_PRICE_OPPORTUNITIES', 'REPORT_TILL_PRICES', 'REPORT_RECEIPTS', 'REPORT_BASE_PURCHASES',
    'REPORT_OVERPAYMENTS', 'REPORT_STORE_ARTICLES', 'REPORT_LOW_MARGINS', 'REPORT_SHELF_PRICES',
    'REPORT_SUPPLIER_TURNOVER', 'REPORT_LOYALTY', 'REPORT_MISSING_ASSORTMENT', 'REPORT_CURRENT_PROMOTIONS',
    'REPORT_PROMOTIONS', 'REPORT_GRATIS', 'REPORT_PROTOCOLS', 'REPORT_ZERO_STOCK',
    'REPORT_SLOW_MOVING', 'REPORT_STOCK_GAPS', 'REPORT_NEGATIVE_STOCK', 'REPORT_ARTICLE_LIST',
    'DELI_ORDERS', 'DELI_PRICES', 'DELI_PRODUCTION', 'SMOKEHOUSE_RECIPES',
    'BUTCHER_PRODUCTION', 'REPORT_COUNTER', 'REPORT_DELI_COSTS', 'INVENTORY',
    'INVENTORY_COUNT', 'STOCKTAKE', 'PROTOCOL_ENTRY', 'IMPORTS',
    'ARTICLE_CHANGES', 'SHELF_MAP', 'SHELF_EXPIRY', 'SHELF_ROUNDS',
    'COLLECTOR_LISTS', 'COLLECTOR_INVENTORIES', 'COLLECTOR_ORDERS', 'COLLECTOR_PROMOTIONS',
    'COLLECTOR_DEVICES', 'STAFF', 'STAFF_SCHEDULE', 'STAFF_TIME',
    'STAFF_RECORDS', 'CASH_REPORT', 'HIERARCHY', 'ACCOUNTS',
    'STORE_LOG', 'STORE_AGENT'
]) as module;
