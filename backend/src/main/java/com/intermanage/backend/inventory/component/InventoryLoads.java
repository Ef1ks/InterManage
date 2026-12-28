package com.intermanage.backend.inventory.component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.agent.component.InventoryMacro;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.collector.dto.CollectorFileDtos.Again;
import com.intermanage.backend.dataentry.component.InventoryFile;

/**
 * Czy plik inwentaryzacji wolno wczytać do Mercalys. Mercalys dodaje ilości z każdego wczytania, więc plik, który już
 * wszedł albo właśnie wchodzi, nie idzie drugi raz ({@link Again#BLOCKED}). Makro, które stanęło przed wczytaniem,
 * wolno powtórzyć od razu, a gdy nie wiadomo, czy plik wszedł, osoba najpierw sprawdza to w Mercalys
 * ({@link Again#CONFIRM}).
 */
@Component
public class InventoryLoads {

    private static final Set<AgentMacroStatus> IN_MERCALYS = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED,
            AgentMacroStatus.RUNNING, AgentMacroStatus.DONE);

    private final AgentMacroJobRepository jobs;

    public InventoryLoads(AgentMacroJobRepository jobs) {
        this.jobs = jobs;
    }

    /** Stan po nazwie pliku; każda nazwa ma wpis, także bez makra. */
    public Map<String, CollectorFileDtos.Load> find(UUID storeId, Collection<String> fileNames) {
        if (fileNames.isEmpty()) {
            return Map.of();
        }
        Map<String, List<AgentMacroJob>> byFile = jobs.findByStoreIdAndKindAndReferenceIn(storeId,
                AgentMacroKind.INVENTORY_LOAD, fileNames).stream()
                .collect(Collectors.groupingBy(AgentMacroJob::getReference));
        return fileNames.stream().distinct().collect(Collectors.toMap(Function.identity(),
                name -> state(name, byFile.getOrDefault(name, List.of()))));
    }

    public CollectorFileDtos.Load find(UUID storeId, String fileName) {
        return find(storeId, List.of(fileName)).get(fileName);
    }

    private static CollectorFileDtos.Load state(String fileName, List<AgentMacroJob> jobs) {
        AgentMacroJob last = jobs.stream().max(Comparator.comparing(AgentMacroJob::getCreatedAt)).orElse(null);
        Again again;
        if (InventoryFile.station(fileName) == null
                || jobs.stream().anyMatch(job -> IN_MERCALYS.contains(job.getStatus()))) {
            // Bez znacznika (plik sprzed makra) makro nie znajdzie go w historii, a mógł być wczytany ręcznie.
            again = Again.BLOCKED;
        } else if (last == null || jobs.stream().anyMatch(InventoryLoads::mayHaveLoaded)) {
            again = Again.CONFIRM;
        } else {
            again = Again.ALLOWED;
        }
        return new CollectorFileDtos.Load(last == null ? null : last.getId(),
                last == null ? null : last.getStatus().name(), last == null ? null : last.getResultMessage(), again);
    }

    /** Makro ruszyło i nie wiadomo na pewno, że stanęło przed wczytaniem pliku. */
    private static boolean mayHaveLoaded(AgentMacroJob job) {
        return job.getStartedAt() != null
                && (job.getStepsDone() == null || job.getStepsDone() > InventoryMacro.SAFE_STEPS);
    }
}
