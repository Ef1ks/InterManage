package com.intermanage.backend.mail.entity;

/** Rodzaj maila. Nazwa stałej trafia do bazy, więc istniejących nie zmieniamy. */
public enum MailKind {

    ACCOUNT_ACTIVATION(true),
    /** Link do ustawienia nowego hasła („Nie pamiętasz hasła?” na ekranie logowania). */
    PASSWORD_RESET(true),
    /** Kod weryfikacji dwuetapowej (logowanie albo włączenie kodów na e-mail). */
    TWO_FACTOR_CODE(true),
    BACKUP_FAILED(false),
    /** Poważny alert z wykrywania nieprawidłowości w panelu administratora. */
    ADMIN_ALERT(false);

    private final boolean secret;

    MailKind(boolean secret) {
        this.secret = secret;
    }

    /** Treść zawiera jednorazowy link albo inny sekret: po wysłaniu nie zostaje w bazie. */
    public boolean isSecret() {
        return secret;
    }
}
