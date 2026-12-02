-- Układ ekranu zapisany dla konta (np. przyciski paska i szerokości kolumn Wprowadzania danych), jeden wiersz na konto
-- i klucz ekranu, nadpisywany. Treść to JSON ekranu (front zna jego budowę), data = null to układ domyślny.
create table user_layouts (
    id         uuid primary key,
    user_id    uuid        not null references users (id),
    layout_key text        not null check (layout_key ~ '^[a-z0-9-]{1,40}$'),
    data       text,
    updated_at timestamptz not null,
    unique (user_id, layout_key)
);
