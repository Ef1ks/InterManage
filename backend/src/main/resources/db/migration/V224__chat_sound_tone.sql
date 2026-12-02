-- Dźwięk nowej wiadomości do wyboru: wbudowany (przeglądarka gra go z Web Audio, bez plików) albo własny plik konta.
alter table chat_user_settings
    add column tone text not null default 'CHIME'
        check (tone in ('CHIME', 'DROP', 'PING', 'MARIMBA', 'BELL', 'KNOCK', 'POP', 'BLIP', 'HARP', 'XYLOPHONE',
                        'GLASS', 'RISE', 'DING_DONG', 'CHIRP', 'CUSTOM'));

-- Własny dźwięk konta (MP3, WAV, OGG, M4A do 1 MB). Obowiązuje jeden; wymiana i usunięcie to znacznik.
create table chat_sound_files (
    id           uuid primary key,
    user_id      uuid        not null references users (id),
    name         text        not null,
    content_type text        not null,
    content      bytea       not null,
    created_at   timestamptz not null,
    deleted_at   timestamptz
);

create unique index chat_sound_files_active_uq on chat_sound_files (user_id) where deleted_at is null;
