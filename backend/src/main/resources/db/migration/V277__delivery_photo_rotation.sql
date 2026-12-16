-- Obrót zdjęcia dostawy przy pokazywaniu i druku: stopnie w prawo (0, 90, 180, 270). Plik zdjęcia się nie zmienia.
alter table delivery_photos add column rotation integer not null default 0;
