-- Panel administratora, logi: każde żądanie do API (adres IP, status, czas) i każda próba logowania.
-- Wiersze się nie zmieniają; stare znikają po czasie przechowywania (app.admin.logs.*-retention), bo to dane techniczne.
-- Id to UUID v7 z chwili zdarzenia (zapis idzie paczkami z bufora w pamięci).
create table admin_requests (
    id          uuid primary key,
    occurred_at timestamptz  not null,
    method      varchar(10)  not null,
    path        varchar(500) not null,
    status      integer      not null,
    duration_ms integer      not null,
    ip          varchar(64),
    user_id     uuid,
    username    varchar(150),
    store_id    uuid,
    user_agent  varchar(300)
);

create index admin_requests_time_idx on admin_requests (occurred_at desc, id desc);
create index admin_requests_ip_idx on admin_requests (ip, occurred_at desc);
create index admin_requests_user_idx on admin_requests (user_id, occurred_at desc);

-- channel: WEB, MOBILE, SWITCH (dodanie konta przy przełączaniu), ADMIN (hasło do panelu), ADMIN_CODE (kod z aplikacji).
-- result: SUCCESS, BAD_CREDENTIALS, BLOCKED, NO_STORE, NOT_OWNER, BAD_CODE, CODE_BLOCKED.
create table admin_logins (
    id          uuid primary key,
    occurred_at timestamptz  not null,
    channel     varchar(20)  not null,
    result      varchar(20)  not null,
    username    varchar(150) not null,
    user_id     uuid,
    ip          varchar(64),
    user_agent  varchar(300)
);

create index admin_logins_time_idx on admin_logins (occurred_at desc, id desc);
create index admin_logins_ip_idx on admin_logins (ip, occurred_at desc);
