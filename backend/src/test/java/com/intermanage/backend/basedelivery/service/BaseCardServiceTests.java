package com.intermanage.backend.basedelivery.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;

/**
 * Kaucja nowego artykułu nie zależy od kolejności po makrze plików: szkic z CADBEZP trafia do bazy w osobnym wątku,
 * czasem przed policzeniem kart, czasem po.
 */
class BaseCardServiceTests {

    private static final String EAN = "5900497047708";

    private final ProductRepository products = mock(ProductRepository.class);
    private final ProductCodeRepository codes = mock(ProductCodeRepository.class);
    private final BaseCardService service = new BaseCardService(products, codes);

    @Test
    void newArticleGetsDepositBeforeAndAfterItsDraftIsSaved() {
        when(products.findByStoreIdAndItm8In(any(), any())).thenReturn(List.of());
        when(codes.findCurrentByItm8s(any(), any())).thenReturn(List.of());
        UUID store = UUID.randomUUID();

        for (CatalogProduct product : new CatalogProduct[] { null, draft() }) {
            BaseCardService.Cards cards = service.cards(store, delivery(product));
            assertThat(cards.deposits()).as("szkic: %s", product != null)
                    .containsExactly(new DepositMacro.Item(EAN, (short) 80));
            assertThat(cards.tills()).isEmpty();
            assertThat(cards.macro()).contains("|lstZ45_Consigne_TxtBox|^a80{Tab}");
        }
    }

    private static CatalogProduct draft() {
        return new CatalogProduct(EAN, "0000061652855", null, "7 UP 0.5L PET", null, null, null, null, null, false,
                null, null, null, null, null, null, null, null, false, true, false);
    }

    private static BaseDeliveryResponse delivery(CatalogProduct product) {
        BaseDeliveryLineResponse line = new BaseDeliveryLineResponse(UUID.randomUUID(), 1, "1", null, "61652855", EAN,
                "7 UP 0.5L PET", null, null, "PLA", null, null, null, false, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, product, null, false, null);
        return new BaseDeliveryResponse(UUID.randomUUID(), "09516050082", null, null, null, null, null, null,
                List.of(), List.of(line));
    }
}
