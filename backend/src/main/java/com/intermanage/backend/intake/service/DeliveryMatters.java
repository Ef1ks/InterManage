package com.intermanage.backend.intake.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;

/**
 * Dostawy, przy których automat nie pójdzie dalej bez osoby: wprowadzenie ręczne, błąd i podgląd z pytaniami. Dostawę po
 * terminie zgłasza {@link DeliveryInvoiceService#notifyOverdue}.
 */
@Component
public class DeliveryMatters implements NoticeSource {

    /** Podgląd otwarty przez osobę jest zwykle zatwierdzony od razu; dłużej czekający nikt nie ogląda. */
    private static final Duration PREVIEW_AFTER = Duration.ofMinutes(15);

    private final DeliveryRepository deliveries;

    public DeliveryMatters(DeliveryRepository deliveries) {
        this.deliveries = deliveries;
    }

    @Override
    public Set<ChatNoticeKind> kinds() {
        return Set.of(ChatNoticeKind.DELIVERY_MANUAL, ChatNoticeKind.DELIVERY_FAILED, ChatNoticeKind.DELIVERY_CHECK,
                ChatNoticeKind.DELIVERY_OVERDUE);
    }

    @Override
    public List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now) {
        List<Matter> result = new ArrayList<>();
        for (Delivery delivery : deliveries.findStopped(storeId, now.minus(DeliveryInvoiceService.LOOKBACK))) {
            ChatNoticeKind kind = kind(delivery, now);
            if (kind != null) {
                result.add(matter(kind, delivery, kind == ChatNoticeKind.DELIVERY_CHECK
                                ? "podgląd zmian ma pytania, na które automat sam nie odpowie" : delivery.getEntryError(),
                        since(delivery)));
            }
        }
        known.stream().filter(notice -> notice.getKind() == ChatNoticeKind.DELIVERY_OVERDUE)
                .forEach(notice -> deliveries.findById(UUID.fromString(notice.getSubjectId()))
                        .filter(delivery -> delivery.getCancelledAt() == null
                                && delivery.getEntryState() != EntryState.ENTERED)
                        .ifPresent(delivery -> result.add(matter(ChatNoticeKind.DELIVERY_OVERDUE, delivery, null,
                                notice.getCreatedAt()))));
        return result;
    }

    /** Dostawa stoi i czeka na osobę; {@code null} = nie stoi (albo dopiero ktoś ją ogląda). */
    private static ChatNoticeKind kind(Delivery delivery, Instant now) {
        return switch (delivery.getEntryState()) {
            case MANUAL -> ChatNoticeKind.DELIVERY_MANUAL;
            case FAILED -> ChatNoticeKind.DELIVERY_FAILED;
            case PREVIEW -> since(delivery).isBefore(now.minus(PREVIEW_AFTER)) ? ChatNoticeKind.DELIVERY_CHECK : null;
            case SAVING, CLOSING, ENTERED -> null;
        };
    }

    private static Instant since(Delivery delivery) {
        return delivery.getEntryStartedAt() != null ? delivery.getEntryStartedAt() : delivery.getCreatedAt();
    }

    static Matter matter(ChatNoticeKind kind, Delivery delivery, String detail, Instant since) {
        String number = delivery.getDocumentNumber();
        return new Matter(delivery.getStoreId(), kind, delivery.getId().toString(), DeliveryInvoiceService.name(delivery)
                + (number == null || number.isBlank() ? "" : ", " + number.strip()), detail,
                "/nowe-dostawy?dostawa=" + delivery.getId(), since);
    }

    @Override
    public Optional<UUID> resolvedBy(ChatNotice notice) {
        return deliveries.findById(UUID.fromString(notice.getSubjectId())).map(delivery -> {
            if (delivery.getCancelledBy() != null) {
                return delivery.getCancelledBy().getId();
            }
            // Wprowadzona automatem albo zauważona w fakturach: nie wiadomo, kto to zrobił.
            return !delivery.isEntryAuto() && delivery.getEntryStartedAt() != null
                    && delivery.getEntryStartedAt().isAfter(notice.getCreatedAt()) ? delivery.getEntryStartedBy() : null;
        });
    }
}
