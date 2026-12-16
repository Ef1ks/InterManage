package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.Nip;

/** NIP odczytany ze zdjęcia z pomyłką w jednej cyfrze. */
class NipTests {

    @Test
    void oneWrongDigitIsMisreadNip() {
        assertThat(Nip.isMisreadOf("7511994624", "7811994624")).isTrue();
        assertThat(Nip.isMisreadOf("7811994625", "7811994624")).isTrue();
    }

    @Test
    void validOrMoreDifferentNipIsOtherCompany() {
        assertThat(Nip.isMisreadOf("7811994624", "7811994624")).isFalse();
        assertThat(Nip.isMisreadOf("9261674156", "7811994624")).isFalse();
        assertThat(Nip.isMisreadOf("7521994624", "7811994624")).isFalse();
        assertThat(Nip.isMisreadOf("7511994624", "0000005380")).isFalse();
        assertThat(Nip.isMisreadOf(null, "7811994624")).isFalse();
        assertThat(Nip.isMisreadOf("7511994624", null)).isFalse();
    }
}
