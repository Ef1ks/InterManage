package com.intermanage.backend.produceorder.service;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.produceorder.component.DeliveryDays;
import com.intermanage.backend.produceorder.dto.ProduceDeliveryDays;
import com.intermanage.backend.produceorder.entity.ProduceDeliveryDay;
import com.intermanage.backend.produceorder.mapper.ProduceDeliveryDayMapper;
import com.intermanage.backend.produceorder.repository.ProduceDeliveryDayRepository;

/** Wyjątki od stałych dni dostaw warzyw: przed świętami dostawy bywają w inne dni. */
@Service
public class ProduceDeliveryDayService {

    /** Propozycję można policzyć dla dat z przeszłości, więc stare wyjątki też są potrzebne. */
    private static final int PAST_DAYS = 180;
    private static final int AHEAD_DAYS = 366;

    private final ProduceDeliveryDayRepository days;
    private final AppUserRepository users;
    private final ProduceDeliveryDayMapper mapper;

    public ProduceDeliveryDayService(ProduceDeliveryDayRepository days, AppUserRepository users,
            ProduceDeliveryDayMapper mapper) {
        this.days = days;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public ProduceDeliveryDays list(UUID storeId) {
        return new ProduceDeliveryDays(days.findByStoreIdAndDayGreaterThanEqualAndDeletedAtIsNullOrderByDay(storeId,
                LocalDate.now(StoreTime.ZONE).minusDays(PAST_DAYS)).stream().map(mapper::toDay).toList());
    }

    @Transactional
    public ProduceDeliveryDays.Day add(UUID storeId, LocalDate day, UUID userId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        if (day.isBefore(today.minusDays(PAST_DAYS)) || day.isAfter(today.plusDays(AHEAD_DAYS))) {
            throw ApiException.badRequest("Dzień dostawy może być najwyżej rok naprzód.");
        }
        requireFree(storeId, day);
        return mapper.toDay(days.saveAndFlush(new ProduceDeliveryDay(storeId, day, !DeliveryDays.isRegular(day),
                users.getReferenceById(userId))));
    }

    @Transactional
    public void delete(UUID storeId, UUID id, UUID userId) {
        find(storeId, id).delete(users.getReferenceById(userId));
    }

    @Transactional
    public void restore(UUID storeId, UUID id) {
        ProduceDeliveryDay day = find(storeId, id);
        if (day.getDeletedAt() != null) {
            requireFree(storeId, day.getDay());
            day.restore();
        }
    }

    private void requireFree(UUID storeId, LocalDate day) {
        if (days.existsByStoreIdAndDayAndDeletedAtIsNull(storeId, day)) {
            throw ApiException.conflict("Ten dzień jest już na liście wyjątków.");
        }
    }

    private ProduceDeliveryDay find(UUID storeId, UUID id) {
        return days.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dnia dostawy"));
    }
}
