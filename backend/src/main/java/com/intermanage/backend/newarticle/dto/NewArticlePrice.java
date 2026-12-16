package com.intermanage.backend.newarticle.dto;

import java.math.BigDecimal;

/** Cena sugerowana brutto z marży wymaganej; pusta, gdy nomenklatura i dostawca nie mają marży. */
public record NewArticlePrice(BigDecimal suggested) {
}
