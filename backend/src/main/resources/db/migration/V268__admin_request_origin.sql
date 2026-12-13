-- Żądania w logach panelu administratora: kto je wywołał (USER = osoba, AUTO = odświeżanie w tle i programy sklepu,
-- pusto = program nie podał) i wzorzec ścieżki z kontrolera, po którym panel bierze opis żądania.
alter table admin_requests add column origin varchar(10);
alter table admin_requests add column route varchar(300);
