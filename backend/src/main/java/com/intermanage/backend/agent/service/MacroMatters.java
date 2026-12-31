package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.dataentry.repository.DataEntryPriceControlFileRepository;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;

/**
 * Makra, które stanęły, a ktoś musi po nich coś zrobić: ceny, nowe artykuły, kody MEA, protokoły, korekty i dostawa
 * z bazy. Sprawa znika, gdy to samo makro się uda, ktoś je wznowi albo oznaczy jako zrobione. Automaty co godzinę
 * zgłasza {@link MacroFailureNotifier}, bo dopiero kilka błędów z rzędu jest sprawą dla osoby. Makra zamknięcia dostaw
 * i zleceń z asystenta mają swój stan przy dostawie i w rozmowie z asystentem.
 */
@Component
public class MacroMatters implements NoticeSource {

    /** Starsze nieudane makro ktoś już załatwił albo świadomie zostawił. */
    private static final Duration KEPT = Duration.ofDays(7);

    private static final Set<AgentMacroKind> KINDS = Set.of(AgentMacroKind.PRICE_CONTROL,
            AgentMacroKind.PRODUCT_FILES, AgentMacroKind.MEA_CODES, AgentMacroKind.PROTOCOL,
            AgentMacroKind.CORRECTION, AgentMacroKind.SUPPLIER_ORIGIN, AgentMacroKind.ITM8_COLLECT,
            AgentMacroKind.ITM8_APPLY, AgentMacroKind.BASE_RECEIVE, AgentMacroKind.BASE_CLOSE,
            AgentMacroKind.BASE_CARDS);

    private final AgentMacroJobRepository jobs;
    private final DataEntryPriceControlFileRepository priceFiles;
    private final StoreFileQueueRepository storeFiles;

    public MacroMatters(AgentMacroJobRepository jobs, DataEntryPriceControlFileRepository priceFiles,
            StoreFileQueueRepository storeFiles) {
        this.jobs = jobs;
        this.priceFiles = priceFiles;
        this.storeFiles = storeFiles;
    }

    @Override
    public Set<ChatNoticeKind> kinds() {
        return Set.of(ChatNoticeKind.MACRO_DATA, ChatNoticeKind.MACRO_STORE);
    }

    @Override
    public List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now) {
        // To samo makro ponawiane kilka razy bez skutku to jedna sprawa, z ostatnim powodem.
        Map<String, AgentMacroJob> failed = new LinkedHashMap<>();
        for (AgentMacroJob job : jobs.findUnfinishedFailures(storeId, KINDS, now.minus(KEPT))) {
            if (waits(job)) {
                failed.put(subject(job), job);
            }
        }
        List<Matter> result = new ArrayList<>();
        failed.forEach((subject, job) -> result.add(new Matter(storeId, ChatNoticeKind.MACRO_DATA, subject,
                job.getTitle(), reason(job.getResultMessage()) + hint(job.getKind()), page(job.getKind()), job.getFinishedAt())));
        known.stream().filter(notice -> notice.getKind() == ChatNoticeKind.MACRO_STORE)
                .filter(notice -> !jobs.existsByStoreIdAndKindAndStatusAndFinishedAtAfter(storeId,
                        AgentMacroKind.valueOf(notice.getSubjectId()), AgentMacroStatus.DONE, notice.getCreatedAt()))
                .forEach(notice -> result.add(new Matter(storeId, notice.getKind(), notice.getSubjectId(),
                        notice.getLabel(), notice.getDetail(), notice.getUrl(), notice.getCreatedAt())));
        return result;
    }

    /** Pliki cen i artykułów przechodzą na kolejne makro: nieudane bez swoich plików nie ma już na co czekać. */
    private boolean waits(AgentMacroJob job) {
        return switch (job.getKind()) {
            case PRICE_CONTROL -> priceFiles.findByMacroJobId(job.getId()).stream()
                    .anyMatch(file -> !file.isLoaded() && !file.isDeleted());
            case PRODUCT_FILES -> storeFiles.hasMacroFiles(job.getId());
            default -> true;
        };
    }

    private static String subject(AgentMacroJob job) {
        return switch (job.getKind()) {
            case PRICE_CONTROL, PRODUCT_FILES -> job.getId().toString();
            default -> job.getKind() + (job.getReference() == null ? "" : ":" + job.getReference());
        };
    }

    static String reason(String message) {
        return message == null || message.isBlank() ? "Makro zatrzymało się bez opisu" : message.strip();
    }

    private static String hint(AgentMacroKind kind) {
        return kind == AgentMacroKind.CORRECTION ? "\nSprawdź protokół w Mercalys i dokończ korektę ręcznie" : "";
    }

    /** Strona, z której to makro się zleca, z otwartą listą ostatnich makr: tam jest „Spróbuj ponownie”. */
    private static String page(AgentMacroKind kind) {
        return switch (kind) {
            case MEA_CODES -> "/kody-mea?makra=tak";
            case PROTOCOL -> "/protokoly?makra=tak";
            case ITM8_COLLECT, ITM8_APPLY, BASE_RECEIVE, BASE_CLOSE, BASE_CARDS -> "/dostawa-z-bazy?makra=tak";
            default -> "/wprowadzanie-danych?makra=tak";
        };
    }
}
