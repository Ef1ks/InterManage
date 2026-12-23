-- Działy na tle sklepu: wyjaśnienie AI, dlaczego dział rośnie wyraźnie szybciej albo wolniej niż cały sklep. Klucz to
-- skrót faktów wysłanych do modelu (facts_hash), więc te same fakty nie idą do modelu drugi raz. Fakty zawierają sklepy
-- porównania danej osoby, więc osoba bez dostępu do sklepu nie dostanie wyjaśnienia z jego liczbami. Dane techniczne
-- (pamięć odpowiedzi modelu), bez usuwania.
create table department_growth_notes (
    id           uuid primary key,
    store_id     uuid         not null references stores (id),
    region_code  varchar(2)   not null,
    facts_hash   varchar(64)  not null,
    why          varchar(700) not null,
    other_stores varchar(500),
    actions      varchar(900) not null,
    caution      varchar(300),
    confidence   varchar(10)  not null,
    created_at   timestamptz  not null,
    constraint uq_department_growth_notes unique (store_id, facts_hash)
);
