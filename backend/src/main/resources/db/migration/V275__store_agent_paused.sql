-- Agent wyłączony na jakiś czas: klucz działa i komputer utrzymuje kontakt, ale nie dostaje plików, makr ani roli
-- głównego agenta, dopóki ktoś go nie włączy.
alter table store_agents
    add column paused_at timestamptz,
    add column paused_by uuid references users (id) on delete set null;
