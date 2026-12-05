-- Drugi krok logowania do panelu administratora (admin.intermanage.pl): sekret TOTP właściciela, zaszyfrowany
-- kluczem aplikacji (APP_SECRET_KEY). confirmed_at puste = kod jeszcze niepotwierdzony (pierwsze logowanie).
-- last_step: ostatni użyty 30-sekundowy krok, żeby ten sam kod nie zadziałał drugi raz.
-- revoked_at: reset (zgubiony telefon) - następne logowanie przeprowadza przez nowe połączenie aplikacji.
create table admin_totp (
    id               uuid primary key,
    user_id          uuid        not null references users (id),
    secret_encrypted text        not null,
    confirmed_at     timestamptz,
    last_step        bigint      not null default 0,
    created_at       timestamptz not null default now(),
    revoked_at       timestamptz
);

create unique index admin_totp_user_uq on admin_totp (user_id) where revoked_at is null;
