package com.intermanage.backend.leaflet.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.leaflet.entity.PromoLeaflet;
import com.intermanage.backend.leaflet.repository.PromoLeafletRepository;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;

/** Gazetki pobrane z portalu, których nikt z edytujących jeszcze nie otworzył. */
@Component
public class LeafletMatters implements NoticeSource {

    private final PromoLeafletRepository leaflets;

    public LeafletMatters(PromoLeafletRepository leaflets) {
        this.leaflets = leaflets;
    }

    @Override
    public Set<ChatNoticeKind> kinds() {
        return Set.of(ChatNoticeKind.LEAFLET);
    }

    @Override
    public List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now) {
        return leaflets.findByStoreIdAndFromPortalTrueAndSeenAtIsNullAndReplacedAtIsNullOrderByYearDescWeekDesc(storeId)
                .stream().map(leaflet -> new Matter(storeId, ChatNoticeKind.LEAFLET, leaflet.getId().toString(),
                        "Gazetka, tydzień " + leaflet.getWeek() + "/" + leaflet.getYear(),
                        "pozycji " + leaflet.getLineCount(), "/gazetka?gazetka=" + leaflet.getId(),
                        leaflet.getUploadedAt())).toList();
    }

    @Override
    public Optional<UUID> resolvedBy(ChatNotice notice) {
        return leaflets.findById(UUID.fromString(notice.getSubjectId())).map(PromoLeaflet::getSeenBy)
                .map(AppUser::getId);
    }
}
