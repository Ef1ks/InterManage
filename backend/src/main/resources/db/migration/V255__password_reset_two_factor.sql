-- Reset hasła z ekranu logowania: link z maila, w bazie tylko SHA-256 tokenu.
create table password_reset_tokens (
    id         uuid primary key,
    user_id    uuid        not null references users (id),
    token_hash varchar(64) not null unique,
    expires_at timestamptz not null,
    used_at    timestamptz,
    created_at timestamptz not null
);

create index password_reset_tokens_user_idx on password_reset_tokens (user_id);

-- Weryfikacja dwuetapowa konta (Moje konto): aplikacja uwierzytelniająca (TOTP) albo kod na e-mail.
-- Jedna obowiązująca (potwierdzona, bez revoked_at) na konto; wyłączenie i zmiana to znacznik revoked_at.
create table user_two_factor (
    id               uuid primary key,
    user_id          uuid        not null references users (id),
    method           varchar(10) not null check (method in ('TOTP', 'EMAIL')),
    secret_encrypted text,
    last_step        bigint      not null default 0,
    confirmed_at     timestamptz,
    created_at       timestamptz not null,
    revoked_at       timestamptz
);

create unique index user_two_factor_active_uq on user_two_factor (user_id)
    where revoked_at is null and confirmed_at is not null;

-- Drugi krok logowania i potwierdzenie kodu z maila przy włączaniu: token (logowanie) i kod (e-mail) jako SHA-256.
create table user_two_factor_challenges (
    id           uuid primary key,
    user_id      uuid        not null references users (id),
    purpose      varchar(20) not null,
    method       varchar(10) not null,
    token_hash   varchar(64) unique,
    code_hash    varchar(64),
    remember_me  boolean     not null default false,
    attempts     integer     not null default 0,
    expires_at   timestamptz not null,
    completed_at timestamptz,
    created_at   timestamptz not null
);

create index user_two_factor_challenges_user_idx on user_two_factor_challenges (user_id);

-- Powiadomienia o nowych wersjach programów z „Do pobrania” (RetiloDo, ARetilo): domyślnie wyłączone,
-- każdy włącza sam w Moim koncie.
alter table users
    add column download_notifications boolean not null default false;
