package com.intermanage.backend.promotion.service;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.promotion.dto.EndingPromotions;
import com.intermanage.backend.promotion.dto.PromotionRemovalRequest;
import com.intermanage.backend.promotion.entity.PromotionRemoval;
import com.intermanage.backend.promotion.mapper.PromotionMapper;
import com.intermanage.backend.promotion.repository.PromotionRemovalRepository;
import com.intermanage.backend.promotion.repository.PromotionRemovalRepository.EndingRow;

/**
 * Kończące się promocje do zdjęcia oznaczeń z sali: pracownik sprawdza w telefonie artykuły, których promocja się
 * skończyła (albo kończy dziś i jutro), i oznacza „zdjęte”.
 */
@Service
public class EndingPromotionService {

    /** Promocje zakończone najwyżej tyle dni temu; starsze znikają z listy, nawet bez oznaczenia. */
    static final int LOOKBACK_DAYS = 7;

    /** Promocje kończące się najwyżej tyle dni naprzód (dziś i jutro). */
    static final int AHEAD_DAYS = 1;

    private final PromotionRemovalRepository removals;
    private final AppUserRepository users;
    private final PromotionMapper mapper;

    public EndingPromotionService(PromotionRemovalRepository removals, AppUserRepository users,
            PromotionMapper mapper) {
        this.removals = removals;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public EndingPromotions list(UUID storeId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate from = today.minusDays(LOOKBACK_DAYS);
        LocalDate to = today.plusDays(AHEAD_DAYS);
        return new EndingPromotions(today, from, to,
                removals.findEnding(storeId, from, to).stream().map(EndingPromotionService::item).toList());
    }

    /** Drugie oznaczenie tego samego zostawia pierwsze, więc podwójne dotknięcie niczego nie psuje. */
    @Transactional
    public EndingPromotions.Removal remove(UUID storeId, PromotionRemovalRequest request, UUID userId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        if (request.endDate().isBefore(today.minusDays(LOOKBACK_DAYS))
                || request.endDate().isAfter(today.plusDays(AHEAD_DAYS))) {
            throw ApiException.badRequest("Tej promocji nie ma już na liście kończących się promocji");
        }
        String itm8 = request.itm8().trim();
        PromotionRemoval removal = removals.findActive(storeId, itm8, request.endDate())
                .orElseGet(() -> removals.save(new PromotionRemoval(storeId, itm8, request.endDate(),
                        users.findById(userId).orElseThrow())));
        return mapper.toRemoval(removal);
    }

    @Transactional
    public void cancel(UUID storeId, UUID id, UUID userId) {
        removals.findActiveInStore(storeId, id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono oznaczenia"))
                .cancel(users.getReferenceById(userId));
    }

    private static EndingPromotions.Item item(EndingRow row) {
        return new EndingPromotions.Item(row.getItm8(), row.getEan(), row.getName(), row.getBrand(), row.getStock(),
                row.getRegionCode(), row.getRegionName(), row.getStartDate(), row.getEndDate(), row.getPromoPrice(),
                row.getRegularPrice(), row.getSource(),
                row.getNextFrom() == null ? null
                        : new EndingPromotions.Next(row.getNextFrom(), row.getNextTo(), row.getNextPrice()),
                row.getRemovalId() == null ? null
                        : new EndingPromotions.Removal(row.getRemovalId(), row.getRemovedAt(), row.getRemovedBy()));
    }
}
