package com.intermanage.backend.store.entity;

import com.intermanage.backend.common.exception.ApiException;

/**
 * Protokół generowany z tabeli wprowadzania danych jako plik PROTO{@link #number} dla programu sklepu. Nazwa stałej
 * trafia do bazy (protokoły ukryte w sklepie), więc istniejących nie zmieniamy.
 */
public enum ProtocolKind {

    LIQUIDATION(1, "Likwidacje"),
    STORE_NEEDS(2, "Potrzeby sklepu"),
    ADVERTISING(3, "Reklama"),
    DONATION(4, "Darowizna"),
    REPRESENTATION(5, "Reprezentacja"),
    TRANSFER(6, "MM");

    private final int number;
    private final String label;

    ProtocolKind(int number, String label) {
        this.number = number;
        this.label = label;
    }

    /** MM jest zawsze dla wskazanego sklepu, więc powstaje w module MM, a nie jako sam plik. */
    public static void requireNotTransfer(ProtocolKind kind) {
        if (kind == TRANSFER) {
            throw ApiException.conflict("MM musi mieć sklep, dla którego jest towar. Odśwież stronę i wybierz go przy "
                    + "tworzeniu MM");
        }
    }

    public int number() {
        return number;
    }

    public String label() {
        return label;
    }
}
