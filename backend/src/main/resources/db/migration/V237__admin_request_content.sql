-- Logi żądań w panelu administratora: parametry z adresu i treść żądań zmieniających dane (bez sekretów, skrócone,
-- patrz RequestLogContent). Wiersze i tak znikają po app.admin.logs.request-retention.
alter table admin_requests
    add column query varchar(2000),
    add column body  text;
