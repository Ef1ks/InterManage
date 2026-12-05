package com.intermanage.backend.admin.entity;

/** Wynik próby logowania. Nazwy stałych są w bazie. */
public enum LoginResult {
    SUCCESS,
    /** Zły login albo hasło (albo zablokowane konto: odpowiedź jest ta sama). */
    BAD_CREDENTIALS,
    /** Za dużo nieudanych prób, login czeka. */
    BLOCKED,
    /** Dobre hasło, ale konto nie ma dostępu do żadnego sklepu. */
    NO_STORE,
    /** Dobre hasło do panelu administratora z konta bez roli właściciela. */
    NOT_OWNER,
    /** Błędny kod z aplikacji. */
    BAD_CODE,
    /** Za dużo błędnych kodów, konto czeka. */
    CODE_BLOCKED;

    public boolean failed() {
        return this != SUCCESS;
    }
}
