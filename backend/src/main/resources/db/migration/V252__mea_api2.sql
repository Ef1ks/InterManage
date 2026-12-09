-- Nowe API MEA portalu (mea2, od 30.11.2026; stare /api/mea/ nie dostaje nowych MEA, a formularzy już nie wydaje).
-- Formularz przychodzi jako JSON po numerze MEA, bez ścieżki pliku, a standy są w nim wprost: pozycja standu
-- (stand = true) i jego towary (stand_itm8 = ITM8 standu). Formularze pobrane wcześniej z pliku zostają bez zmian
-- (stand = false, front rozpoznaje je po nazwie).
alter table mea_documents alter column file_path drop not null;

alter table mea_document_lines
    add column stand      boolean     not null default false,
    add column stand_itm8 varchar(13);

-- Formularze, których stare API nie wydało (401 „Brak pliku”), pobiorą się od nowa nowym API.
update mea_documents set attempts = 0, last_error = null, last_attempt_at = null where fetched_at is null;
