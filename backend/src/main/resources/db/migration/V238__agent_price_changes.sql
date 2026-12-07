-- Zmiana cen w Mercalys (makro promocji, zmiana cen z folderu, makro promocji skopiowane do Schowka), która czeka na
-- wydruk oczekujących etykiet i wysłanie cen na kasy: automat rusza po kilku minutach bez kolejnej zmiany, najpóźniej
-- po limicie od pierwszej (PendingLabelsMacroService). Jeden wiersz na sklep, nadpisywany.
create table agent_price_changes (
    store_id uuid primary key references stores (id),
    first_at timestamptz not null,
    last_at  timestamptz not null
);
