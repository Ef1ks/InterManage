-- Wcielenia ITM8. Mercalys i baza dają zwolniony kod (ITM8) innemu towarowi, np. 0000099044893 w 10023: najpierw
-- LM FIRST CUT RED, od 02.12.2026 napój energetyczny. Kolejne EAN-y ITM8 (pary z product_eans i products.ean) łączą
-- się w wyspy: para, która pojawiła się w kartotece dopiero po zniknięciu wszystkich wcześniejszych, zaczyna nowe
-- wcielenie, a jego historia liczy się od nowa. Tabela trzyma tylko wcielenia zamknięte (artykuł usunięty albo kod
-- zajęty przez inny towar), więc dla zwykłego artykułu nie ma tu wierszy i zapytania go nie sprawdzają. Dane
-- techniczne liczone z kartoteki przy każdym imporcie kartoteki i multikodów (ArticleMergeRepository.refresh).
-- until_day: dzień raportu kartoteki, w którym wcielenie było ostatni raz; next_from: dzień, od którego kartoteka ma
-- następne wcielenie (bez niego kod jest wolny); eans: EAN-y wcielenia bez zer wiodących; name: nazwa wcielenia.
create table article_epochs (
    store_id   uuid        not null references stores (id),
    itm8       varchar(13) not null,
    until_day  date        not null,
    next_from  date,
    eans       text[]      not null,
    name       varchar(255),
    primary key (store_id, itm8, until_day)
);

-- Połączenie dotyczy wcielenia, nie samego ITM8: gdy kod dostaje inny towar, połączenie zostaje. Stare wiersze
-- (bez until_day) kończy pierwsze odświeżenie po starcie (ArticleMergeBootstrap).
alter table article_merges add column until_day date;
drop index article_merges_alias_uq;
create unique index article_merges_alias_uq on article_merges (store_id, alias_itm8, until_day) where ended_at is null;

-- Wcielenie linii (dokumentu albo sprzedaży) ITM8 p_itm8 z EAN-em p_ean z dnia p_day: until_day zamkniętego
-- wcielenia albo 'infinity' (bieżące). Najpierw EAN linii; bez EAN-u data przed pojawieniem się następnego
-- wcielenia w kartotece, a z obcym EAN-em data przed ostatnim dniem wcielenia w kartotece (towar z nowym EAN-em
-- przychodzi pod zwolnionym kodem, zanim trafi do raportu kartoteki). Wołana tylko dla ITM8 z wierszami w tabeli.
create function article_line_epoch(p_store uuid, p_itm8 varchar, p_ean varchar, p_day date) returns date
    language sql stable parallel safe as $$
    select coalesce(
        (select min(e.until_day) from article_epochs e
         where e.store_id = p_store and e.itm8 = p_itm8 and ltrim(btrim(p_ean), '0') = any (e.eans)),
        (select min(e.until_day) from article_epochs e
         where e.store_id = p_store and e.itm8 = p_itm8
           and case when coalesce(ltrim(btrim(p_ean), '0'), '') = ''
                    then e.next_from is null or p_day < e.next_from
                    else p_day < e.until_day end),
        date 'infinity')
$$;
