package com.intermanage.backend.agent.component;

import java.time.Duration;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.chat.component.NoticeRetries;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.dataentry.component.CorrectionMacro;
import com.intermanage.backend.inventory.component.InventoryLoads;

/**
 * „Spróbuj ponownie” i „Wznów od kroku” przy wiadomości o makrze, które stanęło. Dostawa z bazy ma ponowienie na swojej
 * stronie, bo jej makro jest częścią większego przebiegu.
 */
@Component
public class MacroNoticeRetries implements NoticeRetries {

    private static final Set<AgentMacroStatus> ACTIVE = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED,
            AgentMacroStatus.RUNNING);
    /** Pliki przechodzą na kolejne makro, więc sprawa jest o jednym zleceniu, a nie o rodzaju. */
    private static final Set<AgentMacroKind> BY_JOB = Set.of(AgentMacroKind.PRICE_CONTROL,
            AgentMacroKind.PRODUCT_FILES);
    /** Sprawa powstaje po końcu makra, a szukamy po chwili zlecenia, która przy kolejce bywa dużo wcześniej. */
    private static final Duration MAX_RUN = Duration.ofDays(2);
    static final String PROGRESS = "Makro czeka albo działa na komputerze sklepu";
    private static final String AGAIN = "Spróbuj ponownie";
    private static final String CORRECTION_CONFIRM = "Makro wpisze całą korektę od początku, w nowym protokole. "
            + "Sprawdź w Mercalys, czy nikt jej już nie dokończył, a niedokończony protokół usuń.";

    private final AgentMacroJobRepository jobs;
    private final InventoryLoads inventoryLoads;

    public MacroNoticeRetries(AgentMacroJobRepository jobs, InventoryLoads inventoryLoads) {
        this.jobs = jobs;
        this.inventoryLoads = inventoryLoads;
    }

    @Override
    public Map<UUID, State> states(Collection<ChatNotice> open) {
        Map<UUID, State> result = new HashMap<>();
        for (ChatNotice notice : open) {
            if (notice.getKind() == ChatNoticeKind.MACRO_STORE) {
                result.put(notice.getId(), automatic(notice));
            } else if (notice.getKind() == ChatNoticeKind.MACRO_DATA) {
                result.put(notice.getId(), macro(notice));
            }
        }
        return result;
    }

    /** Automat co godzinę: to samo co „Pobierz teraz” i „Wywołaj teraz”. */
    private State automatic(ChatNotice notice) {
        AgentMacroKind kind = AgentMacroKind.valueOf(notice.getSubjectId());
        if (jobs.existsActive(notice.getStoreId(), kind)) {
            return new State(null, PROGRESS, null);
        }
        String path = switch (kind) {
            case PENDING_LABELS -> "agent-macros/pending-labels";
            case MARKET_REPORTS -> "market/run";
            case SALES_TODAY -> "today-sales/run";
            default -> null;
        };
        return new State(null, null, path == null ? null : new ChatDtos.NoticeRetry(path, AGAIN, null));
    }

    private State macro(ChatNotice notice) {
        if (running(notice)) {
            return new State(null, PROGRESS, null);
        }
        return related(notice).stream().filter(job -> job.getStatus() == AgentMacroStatus.FAILED)
                .max(Comparator.comparing(AgentMacroJob::getCreatedAt))
                .map(job -> new State(detail(job), null, retry(job))).orElse(new State(null, null, null));
    }

    /** Czy makro z tej sprawy ktoś już ponowił i jeszcze się nie skończyło. */
    public boolean running(ChatNotice notice) {
        List<AgentMacroJob> related = related(notice);
        if (related.stream().anyMatch(job -> ACTIVE.contains(job.getStatus()))) {
            return true;
        }
        return related.stream().filter(job -> BY_JOB.contains(job.getKind())).findFirst()
                .map(job -> jobs.findPending(notice.getStoreId()).stream()
                        .anyMatch(other -> other.getKind() == job.getKind()
                                && other.getCreatedAt().isAfter(job.getCreatedAt())))
                .orElse(false);
    }

    /** Zlecenia, których dotyczy sprawa ({@link #subject}). */
    private List<AgentMacroJob> related(ChatNotice notice) {
        String subject = notice.getSubjectId();
        int colon = subject.indexOf(':');
        Optional<AgentMacroKind> kind = kind(colon < 0 ? subject : subject.substring(0, colon));
        if (kind.isEmpty()) {
            return jobs.findByIdAndStoreId(UUID.fromString(subject), notice.getStoreId()).map(List::of)
                    .orElse(List.of());
        }
        if (colon >= 0) {
            return jobs.findByStoreIdAndKindAndReferenceIn(notice.getStoreId(), kind.get(),
                    List.of(subject.substring(colon + 1)));
        }
        List<AgentMacroJob> all = jobs.findByStoreIdAndKindAndReferenceIsNullAndCreatedAtAfter(notice.getStoreId(),
                kind.get(), notice.getCreatedAt().minus(MAX_RUN));
        // Korekty bez faktury to różne bony: tylko ta z wiadomości.
        return kind.get() != AgentMacroKind.CORRECTION ? all
                : all.stream().filter(job -> job.getTitle().equals(notice.getLabel())).toList();
    }

    private static Optional<AgentMacroKind> kind(String name) {
        try {
            return Optional.of(AgentMacroKind.valueOf(name));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Czego dotyczy sprawa o tym makrze: to samo makro ponawiane bez skutku to dalej jedna sprawa. */
    public static String subject(AgentMacroJob job) {
        return BY_JOB.contains(job.getKind()) ? job.getId().toString()
                : job.getKind() + (job.getReference() == null ? "" : ":" + job.getReference());
    }

    public static String reason(String message) {
        return message == null || message.isBlank() ? "Makro zatrzymało się bez opisu" : message.strip();
    }

    /**
     * Powód błędu, a przy korekcie i inwentaryzacji też co zrobić: protokół korekty został w Mercalys otwarty albo
     * zakończony, a drugie wczytanie inwentaryzacji policzyłoby towar podwójnie.
     */
    public String detail(AgentMacroJob job) {
        String hint = switch (job.getKind()) {
            case CORRECTION -> CorrectionMacro.mayBeClosed(job.getMacro(), job.getResultMessage())
                    ? "\nKorekta mogła się już zakończyć. Sprawdź protokół w Mercalys"
                    : "\nSpróbuj ponownie albo dokończ protokół w Mercalys ręcznie";
            case INVENTORY_LOAD -> inventoryCanRepeat(job)
                    ? "\nIlości nie weszły do Mercalys, możesz spróbować ponownie"
                    : "\nIlości mogły już wejść. Sprawdź w inwenturze w Mercalys, zanim wczytasz je jeszcze raz";
            default -> "";
        };
        String reason = reason(job.getResultMessage());
        int room = ChatNotice.DETAIL_LENGTH - hint.length();
        return (reason.length() <= room ? reason : reason.substring(0, room - 1) + "…") + hint;
    }

    /** Plik na pewno nie wszedł do Mercalys (z żadnego wcześniejszego makra), więc nie trzeba niczego sprawdzać. */
    private boolean inventoryCanRepeat(AgentMacroJob job) {
        return job.getReference() != null && inventoryLoads.find(job.getStore().getId(), job.getReference())
                .again() == CollectorFileDtos.Again.ALLOWED;
    }

    private ChatDtos.NoticeRetry retry(AgentMacroJob job) {
        String path = "agent-macros/" + job.getId();
        if (job.getKind() == AgentMacroKind.INVENTORY_LOAD) {
            return inventoryCanRepeat(job) ? new ChatDtos.NoticeRetry(path + "/retry", AGAIN, null) : null;
        }
        if (AgentMacroService.resumable(job)) {
            return new ChatDtos.NoticeRetry(path + "/resume", job.getStepsTotal() > 0
                    ? "Wznów od kroku " + (job.getStepsDone() + 1) + " z " + job.getStepsTotal() : "Wznów", null);
        }
        return switch (job.getKind()) {
            case PRICE_CONTROL, PRODUCT_FILES, PROTOCOL -> new ChatDtos.NoticeRetry(path + "/retry", AGAIN, null);
            case CORRECTION -> CorrectionMacro.mayBeClosed(job.getMacro(), job.getResultMessage()) ? null
                    : new ChatDtos.NoticeRetry(path + "/retry", AGAIN, CORRECTION_CONFIRM);
            case SUPPLIER_ORIGIN -> new ChatDtos.NoticeRetry("agent-macros/supplier-origin/restore", AGAIN, null);
            default -> null;
        };
    }
}
