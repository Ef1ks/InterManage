package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.ScaleCode;

/** Kody wagi: wzór kodu producenta, wspólny początek kodów jednego towaru i kody 24 sklepu. */
class ScaleCodeTests {

    @Test
    void producerCodeGivesTemplateWithoutWeight() {
        assertThat(ScaleCode.producerTemplate("2962525006449")).isEqualTo("2962525000000");
        assertThat(ScaleCode.producerTemplate("02962528006361")).isEqualTo("2962528000000");
        assertThat(ScaleCode.producerTemplate("2962525000000")).isEqualTo("2962525000000");
        assertThat(ScaleCode.family("2962525000000")).isEqualTo("296252");
        assertThat(ScaleCode.isProducerTemplate("2962525000000")).isTrue();
        assertThat(ScaleCode.isProducerTemplate("2962525006449")).isFalse();
    }

    @Test
    void storeInternalAndOrdinaryCodesAreNotProducerCodes() {
        for (String code : new String[] {"2405810012345", "2000000000017", "5900398023634", "296252500644", "", "29a"}) {
            assertThat(ScaleCode.producerTemplate(code)).as(code).isNull();
        }
        assertThat(ScaleCode.producerTemplate(null)).isNull();
        assertThat(ScaleCode.isStoreCode("2405810000000")).isTrue();
        assertThat(ScaleCode.isStoreCode("2962525000000")).isFalse();
    }
}
