package com.intermanage.backend.collector.service;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.collector.entity.CollectorFile;
import com.intermanage.backend.collector.entity.CollectorList;
import com.intermanage.backend.collector.entity.CollectorListProtocol;
import com.intermanage.backend.collector.repository.CollectorFileRepository;
import com.intermanage.backend.collector.repository.CollectorListProtocolRepository;
import com.intermanage.backend.collector.repository.CollectorListRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;

/** Listy z kolektora, z których nikt nic nie zrobił, oraz inwentaryzacje i zamówienia, które czekają na wczytanie. */
@Component
public class CollectorMatters implements NoticeSource {

    /** Dłużej lista albo plik leży już świadomie. */
    private static final Duration KEPT = Duration.ofDays(7);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d.MM HH:mm");

    private final CollectorListRepository lists;
    private final CollectorListProtocolRepository protocols;
    private final CollectorFileRepository files;

    public CollectorMatters(CollectorListRepository lists, CollectorListProtocolRepository protocols,
            CollectorFileRepository files) {
        this.lists = lists;
        this.protocols = protocols;
        this.files = files;
    }

    @Override
    public Set<ChatNoticeKind> kinds() {
        return Set.of(ChatNoticeKind.COLLECTOR_LIST, ChatNoticeKind.COLLECTOR_INVENTORY,
                ChatNoticeKind.COLLECTOR_ORDER);
    }

    @Override
    public List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now) {
        List<Matter> result = new ArrayList<>();
        for (CollectorList list : lists.findWithoutOutput(storeId, now.minus(KEPT))) {
            String name = list.getName() != null ? list.getName() : list.getCollector().getName();
            result.add(new Matter(storeId, ChatNoticeKind.COLLECTOR_LIST, list.getId().toString(), name,
                    "pozycji " + list.getLineCount() + ", z " + at(list.getReceivedAt()),
                    "/kolektory/dane?lista=" + list.getId(), list.getReceivedAt()));
        }
        for (CollectorFile file : files.findWaiting(storeId, now.minus(KEPT))) {
            ChatNoticeKind kind = file.getKind() == CollectorFile.Kind.INVENTORY ? ChatNoticeKind.COLLECTOR_INVENTORY
                    : ChatNoticeKind.COLLECTOR_ORDER;
            String note = file.getNote() == null || file.getNote().isBlank() ? "" : " · " + file.getNote().strip();
            result.add(new Matter(storeId, kind, file.getId().toString(), (kind == ChatNoticeKind.COLLECTOR_ORDER
                    ? "Zamówienie z " : "Inwentaryzacja z ") + at(file.getCreatedAt()) + note,
                    file.getCreatedBy() == null ? null : file.getCreatedBy().getDisplayName(), kind.url(),
                    file.getCreatedAt()));
        }
        return result;
    }

    private static String at(Instant moment) {
        return moment.atZone(StoreTime.ZONE).format(TIME);
    }

    @Override
    public Optional<UUID> resolvedBy(ChatNotice notice) {
        UUID id = UUID.fromString(notice.getSubjectId());
        if (notice.getKind() == ChatNoticeKind.COLLECTOR_LIST) {
            return protocols.findByLists(List.of(id)).stream().map(CollectorListProtocol::getCreatedBy)
                    .filter(by -> by != null).map(AppUser::getId).findFirst();
        }
        return files.findById(id).map(CollectorFile::getLoadedBy).map(AppUser::getId);
    }
}
