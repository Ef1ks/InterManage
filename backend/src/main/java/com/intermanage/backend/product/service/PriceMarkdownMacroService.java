package com.intermanage.backend.product.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.product.dto.PriceMarkdownMacroRequest;
import com.intermanage.backend.product.dto.PriceMarkdownRequest;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;

/**
 * Przecena z karty artykułu zlecona na komputer sklepu (zamiast makra w schowku): artykuł trafia na listę cenówek jak
 * przy kopiowaniu makra, a makro {@code MARKDOWN} wpisuje taryfę z okresem, drukuje oczekujące etykiety
 * i wysyła ceny na kasy.
 */
@Service
public class PriceMarkdownMacroService {

    private final PriceMarkdownService markdowns;
    private final ProductRepository products;
    private final AgentMacroService macros;

    public PriceMarkdownMacroService(PriceMarkdownService markdowns, ProductRepository products,
            AgentMacroService macros) {
        this.markdowns = markdowns;
        this.products = products;
        this.macros = macros;
    }

    @Transactional
    public AgentMacroApi.Job run(UUID storeId, PriceMarkdownMacroRequest request, UUID userId) {
        markdowns.create(storeId, new PriceMarkdownRequest(request.itm8(), request.newPrice(), request.validFrom(),
                request.validTo()), userId);
        Product product = products.findByStoreIdAndItm8(storeId, request.itm8())
                .orElseThrow(() -> ApiException.notFound("Artykułu nie ma w kartotece sklepu: " + request.itm8()));
        String name = product.getName() == null ? product.getEan() : product.getName();
        String macro = RegularPriceMacro.markdown(product.getEan().strip(), product.getItm8(), request.newPrice(),
                request.validFrom(), request.validTo(), vatCode(product.getVatCode()));
        return macros.markdown(storeId, "Przecena: " + name, macro, product.getItm8(), request.agentId(), userId);
    }

    /** Kod stawki z kartoteki jest kodem stawki w Mercalys (1 = 23%, 2 = 8%, 6 = 5%). */
    private static String vatCode(Short code) {
        return code == null || code <= 0 ? null : code.toString();
    }
}
