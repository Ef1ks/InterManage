package com.intermanage.backend.agent.service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.component.ProtocolMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.service.StoreProtoSettingsService;

/**
 * Protokół wprowadzony w Mercalys na komputerze sklepu ({@link ProtocolMacro}) z pliku PROTO, który osoba albo kolektor
 * właśnie zapisali w folderze protokołów. Wydruk i liczbę kopii wybiera się po zapisie pliku (okno protokołu,
 * pytanie na kolektorze). Jeden plik = jedno makro: drugie zlecenie tego samego pliku, póki pierwsze czeka albo trwa
 * albo się udało, dostaje 409, bo wprowadziłoby protokół drugi raz.
 */
@Service
public class ProtocolMacroService {

    private static final List<AgentMacroStatus> BLOCKING = List.of(AgentMacroStatus.QUEUED,
            AgentMacroStatus.OFFERED, AgentMacroStatus.RUNNING, AgentMacroStatus.DONE);

    /** Liczba kopii z poprzedniego makra (bez wydruku: brak PDFPRINTALL). */
    private static final Pattern COPIES = Pattern.compile("(?m)^PDFPRINTALL\\|[^|\\r\\n]*\\|\\d+\\|(\\d+)\\s*$");

    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreProtoSettingsService protoSettings;

    public ProtocolMacroService(AgentMacroService macros, AgentMacroJobRepository jobs,
            StoreProtoSettingsService protoSettings) {
        this.macros = macros;
        this.jobs = jobs;
        this.protoSettings = protoSettings;
    }

    /** Z okna protokołu po zapisie pliku. */
    @Transactional
    public AgentMacroApi.Job run(UUID storeId, AgentMacroApi.ProtocolRequest request, UUID userId) {
        return start(storeId, request.fileName(), request.copies(), request.agentId(), userId, "");
    }

    /** Z kolektora: protokół zamówiony razem z wysyłką listy; {@code collector} to nazwa kolektora do tytułu. */
    @Transactional
    public AgentMacroApi.Job fromCollector(UUID storeId, String fileName, int copies, String collector) {
        return start(storeId, fileName, copies, null, null, collector == null ? "" : " · " + collector);
    }

    /**
     * „Spróbuj ponownie” po nieudanym makrze: ten sam plik i ta sama liczba kopii, makro zbudowane od nowa (dzisiejszy
     * termin, bieżąca wersja makra).
     */
    @Transactional
    public AgentMacroApi.Job retry(UUID storeId, UUID jobId, UUID userId) {
        AgentMacroJob job = jobs.findByIdAndStoreId(jobId, storeId)
                .filter(found -> found.getKind() == AgentMacroKind.PROTOCOL)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono makra"));
        Matcher copies = COPIES.matcher(job.getMacro() == null ? "" : job.getMacro());
        return start(storeId, job.getReference(), copies.find() ? Integer.parseInt(copies.group(1)) : 0, null, userId,
                "");
    }

    private AgentMacroApi.Job start(UUID storeId, String fileName, int copies, UUID agentId, UUID userId,
            String suffix) {
        ProtocolMacro.File file = ProtocolMacro.file(fileName);
        if (file == null) {
            throw ApiException.badRequest("To nie jest plik protokołu z Intermanage: " + fileName);
        }
        if (copies < 0 || copies > ProtocolMacro.MAX_COPIES) {
            throw ApiException.badRequest("Liczba kopii od 0 do " + ProtocolMacro.MAX_COPIES);
        }
        boolean started = jobs.findByStoreIdAndKindAndReferenceIn(storeId, AgentMacroKind.PROTOCOL,
                List.of(file.fileName())).stream().anyMatch(job -> BLOCKING.contains(job.getStatus()));
        if (started) {
            throw ApiException.conflict("Ten protokół jest już wprowadzany albo wprowadzony w Mercalys");
        }
        String folder = protoSettings.get(storeId).folderPath();
        String macro;
        try {
            macro = ProtocolMacro.build(file, folder, LocalDate.now(StoreTime.ZONE), copies);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        String title = "Protokół „" + file.kind().label() + "” " + file.station()
                + (copies > 0 ? " · wydruk " + copies + " kop." : " · bez wydruku") + suffix;
        return macros.protocol(storeId, title.length() <= 200 ? title : title.substring(0, 199) + "…", macro,
                file.fileName(), 1, agentId, userId);
    }
}
