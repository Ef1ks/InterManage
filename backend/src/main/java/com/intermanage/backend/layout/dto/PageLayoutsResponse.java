package com.intermanage.backend.layout.dto;

import java.util.Map;
import java.util.UUID;

/**
 * Wygląd sklepów konta, w {@code /auth/me}, żeby menu miało właściwy układ od pierwszego malowania. Sklepy z tą samą
 * wersją wskazują jeden wpis {@code layouts}; sklep bez wpisu w {@code stores} ma układ domyślny.
 */
public record PageLayoutsResponse(Map<UUID, UUID> stores, Map<UUID, PageLayoutContent> layouts) {
}
