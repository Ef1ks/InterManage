-- Wygląd aplikacji ustawiany przez właściciela: menu boczne, strony z kafelkami modułów, nazwy, opisy i ikony.
-- Każdy zapis to nowa, niezmienna wersja; content to JSON z frontu (features/page-layout), pusty = układ domyślny.
create table page_layouts (
    id         uuid primary key,
    content    text        not null,
    -- „Nadpisz we wszystkich sklepach”: od ostatniej takiej wersji zaczyna też nowy sklep.
    all_stores boolean     not null default false,
    created_at timestamptz not null,
    created_by uuid references users (id),
    undone_at  timestamptz,
    undone_by  uuid references users (id)
);

-- Które sklepy objął zapis i co miały przed nim („Cofnij”); null = układ domyślny.
create table page_layout_stores (
    id                 uuid primary key,
    layout_id          uuid not null references page_layouts (id),
    store_id           uuid not null references stores (id),
    previous_layout_id uuid references page_layouts (id),
    constraint page_layout_stores_uq unique (layout_id, store_id)
);

-- Wersja obowiązująca w sklepie. Brak wiersza = ostatnia zapisana dla wszystkich sklepów.
create table store_page_layouts (
    store_id  uuid primary key references stores (id),
    layout_id uuid references page_layouts (id)
);

-- Dotychczasowa kolejność menu sklepu staje się jego pierwszą wersją. Stara tabela zostaje, ale nic jej już nie czyta.
insert into page_layouts (id, content, created_at, created_by)
select s.id,
       jsonb_build_object('groups', (select jsonb_agg(jsonb_build_object('key', g.key) order by g.place)
                                     from unnest(s.group_order) with ordinality as g (key, place)),
                          'items', jsonb_build_object())::text,
       s.updated_at, s.updated_by
from store_sidebar_settings s
where cardinality(s.group_order) > 0;

insert into page_layout_stores (id, layout_id, store_id)
select gen_random_uuid(), s.id, s.store_id from store_sidebar_settings s where cardinality(s.group_order) > 0;

insert into store_page_layouts (store_id, layout_id)
select s.store_id, s.id from store_sidebar_settings s where cardinality(s.group_order) > 0;
