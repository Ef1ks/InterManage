-- reports: raporty aplikacji pokazane przy odpowiedzi asystenta (JSON: adres z filtrami, nazwa, opis filtrów),
-- data_tables: tabele zbudowane przez serwer z wyników narzędzi (JSON), gdy na pytanie nie ma raportu.
alter table assistant_messages
    add column reports     text,
    add column data_tables text;
