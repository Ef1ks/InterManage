package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.sales.component.DepartmentGrowthModel;
import com.intermanage.backend.sales.component.GeminiDepartmentGrowthModel;

import tools.jackson.databind.json.JsonMapper;

class GeminiDepartmentGrowthModelTests {

    private final GeminiJsonClient gemini = mock(GeminiJsonClient.class);
    private final GeminiDepartmentGrowthModel model = new GeminiDepartmentGrowthModel(gemini);

    @Test
    void singleDepartmentDoesNotNeedItsNumber() {
        answer(24);
        assertThat(model.explain("sklep", List.of("dział"))).singleElement()
                .extracting(DepartmentGrowthModel.Answer::why).isEqualTo("Promocja 24.");
    }

    @Test
    void manyDepartmentsAreMatchedByNumber() {
        answer(2);
        List<DepartmentGrowthModel.Answer> answers = model.explain("sklep", List.of("pierwszy", "drugi"));
        assertThat(answers.get(0)).isNull();
        assertThat(answers.get(1).why()).isEqualTo("Promocja 2.");
    }

    /** Kody działów zamiast numerów: kod 03 nie może dać opisu trzeciemu działowi. */
    @Test
    void departmentCodesInsteadOfNumbersKeepOrder() {
        answer(24, 3, 67);
        assertThat(model.explain("sklep", List.of("24", "03", "67"))).extracting(DepartmentGrowthModel.Answer::why)
                .containsExactly("Promocja 24.", "Promocja 3.", "Promocja 67.");
        answer(24, 3);
        assertThat(model.explain("sklep", List.of("24", "67", "03"))).containsOnlyNulls();
    }

    private void answer(int... numbers) {
        String items = Arrays.stream(numbers).mapToObj(no -> "{\"no\":" + no + ",\"why\":\"Promocja " + no
                + ".\",\"otherStores\":\"\",\"actions\":[],\"caution\":\"\",\"confidence\":\"LOW\"}")
                .collect(Collectors.joining(","));
        when(gemini.generate(any(), any())).thenReturn(
                JsonMapper.builder().build().readTree("{\"items\":[" + items + "]}"));
    }
}
