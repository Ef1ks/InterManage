package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.intake.service.DeliveryInvoiceService;

/** Skrócony numer dokumentu z telefonu kontra pełny numer faktury albo WZ na fakturze, bez bazy. */
class DeliveryInvoiceNumberTests {

    @Test
    void sequenceNumberMatchesFullNumberWithYearAndZeros() {
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH2600031042", "31042")).isTrue();
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH2600031042", "031042")).isTrue();
        assertThat(DeliveryInvoiceService.shortNumber("WZ/31042/12/2026", "31042")).isTrue();
        assertThat(DeliveryInvoiceService.shortNumber("WZ 0031042 (2026-12-09)", "31042")).isTrue();
    }

    @Test
    void prefixInBracketsIsNotPartOfNumber() {
        // Bruno Tassi (2026-12-14): faktura „(S)FS-993/26/12/ZGKR”, odczyt zdjęcia „FS-993/26/12/ZGKR”.
        assertThat(DeliveryInvoiceService.withoutPrefix("(S)FS-993/26/12/ZGKR")).isEqualTo("FS-993/26/12/ZGKR");
        assertThat(DeliveryInvoiceService.withoutPrefix(" (S) FS-993/26/12/ZGKR")).isEqualTo("FS-993/26/12/ZGKR");
        assertThat(DeliveryInvoiceService.withoutPrefix("FS-993/26/12/ZGKR")).isEqualTo("FS-993/26/12/ZGKR");
        assertThat(DeliveryInvoiceService.withoutPrefix("WZ 14803 (2026-12-10)")).isEqualTo("WZ 14803 (2026-12-10)");
        assertThat(DeliveryInvoiceService.withoutPrefix(null)).isNull();
    }

    @Test
    void bareNumberIsInvoiceNumberWithoutLetters() {
        assertThat(DeliveryInvoiceService.bareNumber("FS 90/12/2026", "90/12/2026")).isTrue();
        assertThat(DeliveryInvoiceService.bareNumber("FV/0090/12/2026", "90/12/2026")).isTrue();
        assertThat(DeliveryInvoiceService.bareNumber("FS 91/12/2026", "90/12/2026")).isFalse();
        assertThat(DeliveryInvoiceService.bareNumber("FS 90/12/2026", "WZ 90/12/2026")).isFalse();
        assertThat(DeliveryInvoiceService.bareNumber("FS 25401/12/MAG/2026", "25401/12/2026")).isFalse();
        assertThat(DeliveryInvoiceService.bareNumber("FS 263/MAG/12/2026", "263/MAG/12/2026")).isTrue();
        assertThat(DeliveryInvoiceService.bareNumber("FS 2039/10/2026/FA", "2039/10/2026/WZ")).isFalse();
        assertThat(DeliveryInvoiceService.bareNumber("FS 31042", "31042")).isFalse();
        assertThat(DeliveryInvoiceService.bareNumber(null, "90/12/2026")).isFalse();
    }

    @Test
    void otherNumbersDoNotMatch() {
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH2600031043", "31042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH261231042", "31042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH2600131042", "31042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber("WZ/31042/345/2026", "31042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber("IFSYH2600031042", "WZ31042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber("FV/0042/12/2026", "042")).isFalse();
        assertThat(DeliveryInvoiceService.shortNumber(null, "31042")).isFalse();
    }
}
