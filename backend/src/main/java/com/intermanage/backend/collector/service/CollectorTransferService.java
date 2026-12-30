package com.intermanage.backend.collector.service;

import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;

import org.springframework.stereotype.Service;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.collector.dto.CollectorTransferRequest;
import com.intermanage.backend.collector.entity.CollectorList;
import com.intermanage.backend.collector.entity.CollectorListOutput;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.service.TransferIssueService;

/** MM z list kolektora: ze strony (kilka list razem) i zamówiona na kolektorze przy wysyłce listy. */
@Service
public class CollectorTransferService {

    /** Oznaczenie listy, z której MM czeka jeszcze na sklep albo artykuł (nie ma pliku). */
    private static final String UNFINISHED = "MM czeka na dokończenie";

    private final CollectorListService lists;
    private final TransferIssueService issues;
    private final TransferStores stores;

    public CollectorTransferService(CollectorListService lists, TransferIssueService issues, TransferStores stores) {
        this.lists = lists;
        this.issues = issues;
        this.stores = stores;
    }

    /** MM z wybranych list; z listy, z której już jest MM, drugiej nie zrobi. */
    public TransferNoteResponse issue(UUID storeId, CollectorTransferRequest request, AppUserPrincipal principal) {
        if (request.ids().stream().anyMatch(id -> lists.hasOutput(id, CollectorListOutput.TRANSFER))) {
            throw ApiException.conflict("Z tej listy jest już MM");
        }
        TransferNoteResponse note = issues.issue(storeId, new TransferNoteRequests.Issue(request.storeId(), null,
                request.copies(), rows(storeId, request.ids()).stream()
                        .map(row -> new TransferNoteRequests.IssueLine(code(row), row.quantity())).toList(), false,
                request.documentId(), request.separate(), null), principal);
        lists.markSaved(storeId, CollectorListOutput.TRANSFER, request.ids(), fileName(note), principal.getId());
        return note;
    }

    private List<CollectorListDetails.Row> rows(UUID storeId, List<UUID> ids) {
        return lists.details(storeId, ids).rows().stream().filter(row -> row.quantity().signum() != 0).toList();
    }

    private static String code(CollectorListDetails.Row row) {
        return row.itm8() == null || row.itm8().isBlank() ? row.ean() : row.itm8();
    }

    private static String fileName(TransferNoteResponse note) {
        return note.fileName() == null ? UNFINISHED : note.fileName();
    }

    /**
     * MM zamówiona na kolektorze; powtórzona wysyłka tej samej listy niczego nie robi drugi raz. {@code target}: numer
     * sklepu wybranego na kolektorze (starszy program go nie wysyła). Zwraca „ok” albo co trzeba dokończyć w aplikacji.
     */
    public String fromCollector(CollectorContext context, UUID listId, String target, int copies) {
        CollectorList list = lists.collectorList(context, listId);
        if (lists.hasOutput(listId, CollectorListOutput.TRANSFER)) {
            return "ok";
        }
        TransferIssueService.DeviceIssue issue = issues.fromDevice(list.getStoreId(), context.name(), target,
                rows(list.getStoreId(), List.of(listId)).stream()
                        .map(row -> new TransferIssueService.Wanted(code(row), row.name(), row.quantity())).toList(),
                copies);
        lists.markSaved(list.getStoreId(), CollectorListOutput.TRANSFER, List.of(listId), fileName(issue.note()), null);
        lists.published(context, listId, CollectorListOutput.TRANSFER);
        return issue.waiting() == null ? "ok" : issue.waiting();
    }

    /** Sklepy tej samej firmy, na które kolektor może zrobić MM. */
    public List<Store> targets(UUID storeId) {
        return stores.allowed(storeId);
    }

    /** Wersja listy sklepów: kolektor pobiera ją tylko po zmianie. */
    public static String version(List<Store> targets) {
        CRC32 crc = new CRC32();
        targets.forEach(store -> crc.update((store.getNumber() + "\t" + store.getName() + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return targets.isEmpty() ? "" : Long.toHexString(crc.getValue());
    }
}
