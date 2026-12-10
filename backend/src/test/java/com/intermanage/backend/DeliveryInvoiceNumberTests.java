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
