package com.intermanage.backend.assistant.component;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.store.dto.StoreSummary;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lokalny ITM8 z innego sklepu nie może otworzyć naszego artykułu o tym samym numerze (31.12.2026, świeczka). */
class AssistantForeignNumberTests {

    private static final String LOCAL = "0000099000324";
    private static final StoreSummary OTHER = new StoreSummary(UUID.randomUUID(), "10010", "Batorego", true, false);

    private final AssistantTools.Context context = new AssistantTools.Context(UUID.randomUUID(), null);

    @Test
    void localNumberKnownOnlyFromOtherStoreIsRefused() {
        context.foreignFound(LOCAL, OTHER);

        assertThat(context.foreignNumber(json("{\"itm8\":\"99000324\"}"))).isEqualTo("99000324");
        assertThat(context.foreignNumber(json("{\"items\":[{\"code\":\"0000099000324\"}]}"))).isEqualTo("99000324");
        assertThat(context.foreignNumber(json("{\"itm8\":\"99000325\"}"))).isNull();
    }

    @Test
    void nationalNumberIsTheSameEverywhere() {
        context.foreignFound("0000061000009", OTHER);

        assertThat(context.foreignNumber(json("{\"itm8\":\"61000009\"}"))).isNull();
    }

    @Test
    void numberFromOurCatalogOrFromThePersonIsOurs() {
        context.foreignFound(LOCAL, OTHER);
        context.ownFound(LOCAL);
        assertThat(context.foreignNumber(json("{\"itm8\":\"99000324\"}"))).isNull();

        AssistantTools.Context typed = new AssistantTools.Context(UUID.randomUUID(), null);
        typed.foreignFound(LOCAL, OTHER);
        typed.question("pokaż 99000324");
        assertThat(typed.foreignNumber(json("{\"itm8\":\"99000324\"}"))).isNull();
    }

    private static JsonNode json(String text) {
        return JsonMapper.builder().build().readTree(text);
    }
}
