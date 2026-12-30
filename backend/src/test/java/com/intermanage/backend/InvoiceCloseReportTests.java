package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.InvoiceCloseReport;

class InvoiceCloseReportTests {

    @Test
    void onlyInvoicesFromClosedSectionsAreClosed() {
        String message = """
                Kody utworzone teraz: 1
                Bony z listy: 3

                Nr BL -> Nr Zamów:
                997/2026 -> 11798
                FS 913/MAG/12/2026 -> 11795
                FV/307/2026 -> 11796

                Nagłówki wpisane:\s
                11796 FV/307/2026
                Wszystkie nagłówki są wpisane.

                Zamknięte:\s
                11798 997/2026
                Już zamknięte wcześniej (nie ma na liście):
                11795
                POMINIĘTE:
                11796: w nagłówku jest "1" zamiast FV/307/2026
                Sprawdź pominięte dostawy.""";
        assertThat(InvoiceCloseReport.closed(message, "997/2026")).isTrue();
        assertThat(InvoiceCloseReport.closed(message, "FS 913/MAG/12/2026")).isTrue();
        assertThat(InvoiceCloseReport.closed(message, "FV/307/2026")).isFalse();
    }

    @Test
    void macroStoppedAtListClosesNothing() {
        // 10023, 30.12.2026: makro „bez błędu”, a kody są, zamknięć nie ma.
        String message = """
                Kody utworzone teraz: 1
                Bony z listy: 2

                Nr BL -> Nr Zamów:
                997/2026 -> 11798

                BEZ WYNIKU, sprawdź ręcznie:
                FS 6188/2026 (dostawca 247)

                Koniec listy.""";
        assertThat(InvoiceCloseReport.closed(message, "997/2026")).isFalse();
        assertThat(InvoiceCloseReport.closed(message, "FS 6188/2026")).isFalse();
        assertThat(InvoiceCloseReport.closed(null, "FS 6188/2026")).isTrue();
    }

    /** Treść strony integracji na końcu raportu to zapis Mercalys, a nie lista zamkniętych dostaw. */
    @Test
    void integrationPageTextIsNotAResult() {
        String message = """
                Bony z listy: 1

                Nr BL -> Nr Zamów:
                997/2026 -> 11798

                Zamknięte:\s
                11798 997/2026

                Wynik integracji plików:
                FS 6188/2026 -> 11799
                Zamknięte: 1
                11799 ¦ FS 6188/2026""";
        assertThat(InvoiceCloseReport.closed(message, "997/2026")).isTrue();
        assertThat(InvoiceCloseReport.closed(message, "FS 6188/2026")).isFalse();
    }
}
