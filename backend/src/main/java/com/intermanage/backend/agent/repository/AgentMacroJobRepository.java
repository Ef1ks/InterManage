package com.intermanage.backend.agent.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;

import jakarta.persistence.LockModeType;

public interface AgentMacroJobRepository extends JpaRepository<AgentMacroJob, UUID> {

    /**
     * Jedna kolejka makr sklepu naraz, do końca transakcji. Blokada samych wierszy nie wystarcza: dwa równoległe
     * zlecenia nie widzą swoich nowych wierszy i oba dostałyby ten sam komputer. Bierze się ją przed blokadą wierszy
     * makr, inaczej dwie transakcje czekałyby na siebie.
     */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    Integer lockQueue(String key);

    /** Trwające makra sklepu (najwyżej jedno na komputer), z blokadą: przydział komputera robi jedno żądanie naraz. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select j from AgentMacroJob j
            where j.store.id = :storeId and j.status in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING)""")
    List<AgentMacroJob> findActiveForUpdate(UUID storeId);

    /** Komputery sklepu, na których odlicza albo trwa makro (bez blokady). */
    @Query("""
            select j.agentId from AgentMacroJob j
            where j.store.id = :storeId and j.agentId is not null and j.status in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING)""")
    Set<UUID> findBusyAgentIds(UUID storeId);

    /** Czy w sklepie odlicza albo trwa makro tego rodzaju (bez blokady). */
    @Query("""
            select count(j) > 0 from AgentMacroJob j
            where j.store.id = :storeId and j.kind = :kind and j.status in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING)""")
    boolean existsActive(UUID storeId, com.intermanage.backend.agent.entity.AgentMacroKind kind);

    /** Czy w sklepie trwa makro albo skończyło się po {@code since} (zdarzenia z folderu przychodzą z opóźnieniem). */
    @Query("""
            select count(j) > 0 from AgentMacroJob j
            where j.store.id = :storeId and (j.status in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING) or j.finishedAt > :since)""")
    boolean anyRunningSince(UUID storeId, Instant since);

    /** Kolejka sklepu od najstarszego zlecenia, z blokadą (przydział idzie po jednym żądaniu naraz). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select j from AgentMacroJob j
            where j.store.id = :storeId and j.status = com.intermanage.backend.agent.entity.AgentMacroStatus.QUEUED
            order by j.createdAt, j.id""")
    List<AgentMacroJob> findQueuedForUpdate(UUID storeId);

    /** Makra, po których dostawcy bazy mogą mieć jeszcze Pochodz. 2 (także trwające), od najstarszego. */
    @Query("""
            select j from AgentMacroJob j
            where j.store.id = :storeId and j.originChangedAt is not null and j.originRestoredAt is null
            order by j.originChangedAt""")
    List<AgentMacroJob> findOriginPending(UUID storeId);

    /** Id zleceń w kolejce sklepu po kolei (do miejsca w kolejce). */
    @Query("""
            select j.id from AgentMacroJob j
            where j.store.id = :storeId and j.status = com.intermanage.backend.agent.entity.AgentMacroStatus.QUEUED
            order by j.createdAt, j.id""")
    List<UUID> findQueuedIds(UUID storeId);

    /** Komputery, na których skończyły się po {@code since} makra osoby tych rodzajów, od ostatniego. */
    @Query("""
            select j.agentId from AgentMacroJob j
            where j.store.id = :storeId and j.createdBy.id = :userId and j.kind in :kinds
              and j.agentId is not null and j.startedAt is not null and j.finishedAt > :since
            order by j.finishedAt desc""")
    List<UUID> findFinishedAgentIds(UUID storeId, UUID userId, Collection<AgentMacroKind> kinds, Instant since,
            Limit limit);

    /** Najnowsze makro sklepu tego rodzaju (do odstępów makr serwera co godzinę). */
    Optional<AgentMacroJob> findFirstByStoreIdAndKindOrderByCreatedAtDesc(UUID storeId, AgentMacroKind kind);

    /** Najnowsze makro tego rodzaju poza podanymi stanami (np. podjęte przez komputer, bez anulowanych). */
    Optional<AgentMacroJob> findFirstByStoreIdAndKindAndStatusNotInOrderByCreatedAtDesc(UUID storeId,
            AgentMacroKind kind, Collection<AgentMacroStatus> statuses);

    /** Ostatnie makro z automatu (bez osoby): od niego liczy się harmonogram, „Wywołaj teraz” go nie przesuwa. */
    Optional<AgentMacroJob> findFirstByStoreIdAndKindAndCreatedByIsNullOrderByCreatedAtDesc(UUID storeId,
            AgentMacroKind kind);

    /** Ostatnie makro z „Wywołaj teraz” (z osobą) w danym stanie, np. udane: zeruje dzienny licznik błędów automatu. */
    Optional<AgentMacroJob> findFirstByStoreIdAndKindAndStatusAndCreatedByIsNotNullOrderByCreatedAtDesc(UUID storeId,
            AgentMacroKind kind, AgentMacroStatus status);

    /** Makra sklepu tego rodzaju w danym stanie zlecone po chwili (np. kody MEA sprawdzone niedawno). */
    List<AgentMacroJob> findByStoreIdAndKindAndStatusAndCreatedAtAfter(UUID storeId, AgentMacroKind kind,
            AgentMacroStatus status, Instant after);

    /** Makra sklepu tego rodzaju w kilku stanach zlecone po chwili (np. kody MEA już sprawdzone). */
    List<AgentMacroJob> findByStoreIdAndKindAndStatusInAndCreatedAtAfter(UUID storeId, AgentMacroKind kind,
            Collection<AgentMacroStatus> statuses, Instant after);

    /** Makra automatu (bez osoby) tego rodzaju zlecone po chwili, np. dzisiejsze aktualizacje danych z serwera. */
    List<AgentMacroJob> findByStoreIdAndKindAndCreatedByIsNullAndCreatedAtAfter(UUID storeId, AgentMacroKind kind,
            Instant after);

    long countByStoreIdAndKindAndStatusAndCreatedByIsNullAndCreatedAtAfter(UUID storeId, AgentMacroKind kind,
            AgentMacroStatus status, Instant after);

    /** Makro bez treści (bywa duża), do listy ostatnich makr sklepu. */
    interface Recent {
        UUID getId();

        AgentMacroKind getKind();

        String getTitle();

        String getReference();

        AgentMacroStatus getStatus();

        UUID getAgentId();

        List<UUID> getDeclinedAgentIds();

        String getRequestedBy();

        Instant getCreatedAt();

        Instant getOfferedAt();

        Instant getStartedAt();

        Instant getFinishedAt();

        String getResultMessage();

        List<String> getResultCodes();

        int getItemCount();

        String getWaitReason();

        int getStepsTotal();

        Integer getStepsDone();

        Instant getResumedAt();
    }

    /** Trwające i ostatnie makra sklepu, od najnowszego. */
    @Query("""
            select j.id as id, j.kind as kind, j.title as title, j.reference as reference, j.status as status,
                   j.agentId as agentId, j.declinedAgentIds as declinedAgentIds, u.displayName as requestedBy,
                   j.createdAt as createdAt, j.offeredAt as offeredAt, j.startedAt as startedAt,
                   j.finishedAt as finishedAt, j.resultMessage as resultMessage, j.resultCodes as resultCodes,
                   j.itemCount as itemCount, j.waitReason as waitReason, j.stepsTotal as stepsTotal,
                   j.stepsDone as stepsDone, j.resumedAt as resumedAt
            from AgentMacroJob j left join j.createdBy u
            where j.store.id = :storeId and j.createdAt > :after and j.status not in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.QUEUED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING)
            order by j.createdAt desc""")
    List<Recent> findRecent(UUID storeId, Instant after, Limit limit);

    /** Trwające i czekające makra sklepu, wszystkie bez względu na wiek (kolejka nie wygasa). */
    @Query("""
            select j.id as id, j.kind as kind, j.title as title, j.reference as reference, j.status as status,
                   j.agentId as agentId, j.declinedAgentIds as declinedAgentIds, u.displayName as requestedBy,
                   j.createdAt as createdAt, j.offeredAt as offeredAt, j.startedAt as startedAt,
                   j.finishedAt as finishedAt, j.resultMessage as resultMessage, j.resultCodes as resultCodes,
                   j.itemCount as itemCount, j.waitReason as waitReason, j.stepsTotal as stepsTotal,
                   j.stepsDone as stepsDone, j.resumedAt as resumedAt
            from AgentMacroJob j left join j.createdBy u
            where j.store.id = :storeId and j.status in (
                com.intermanage.backend.agent.entity.AgentMacroStatus.QUEUED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.OFFERED,
                com.intermanage.backend.agent.entity.AgentMacroStatus.RUNNING)
            order by j.createdAt desc""")
    List<Recent> findPending(UUID storeId);

    Optional<AgentMacroJob> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByStoreIdAndKindAndStatusAndFinishedAtAfter(UUID storeId, AgentMacroKind kind,
            AgentMacroStatus status, Instant after);

    /**
     * Nieudane makra, których nikt nie wznowił i po których to samo (rodzaj i odnośnik) się jeszcze nie udało, od
     * najstarszego. Dostawę z bazy zamyka też jej zakończenie. Pliki cen i artykułów nie mają odnośnika, a kolejny
     * plik to inna sprawa, więc ich późniejsze udane makro nic nie zamyka.
     */
    @Query("""
            select j from AgentMacroJob j
            where j.store.id = :storeId and j.kind in :kinds and j.finishedAt > :after and j.resumedAt is null
              and j.status = com.intermanage.backend.agent.entity.AgentMacroStatus.FAILED
              and not exists (
                select 1 from AgentMacroJob n where n.store.id = :storeId and n.createdAt > j.createdAt
                  and n.status = com.intermanage.backend.agent.entity.AgentMacroStatus.DONE
                  and (n.kind = j.kind and n.reference = j.reference
                    or n.kind = com.intermanage.backend.agent.entity.AgentMacroKind.BASE_CLOSE
                      and n.reference = j.reference
                    or n.kind = j.kind and n.reference is null and j.reference is null
                      and j.kind not in (com.intermanage.backend.agent.entity.AgentMacroKind.PRICE_CONTROL,
                        com.intermanage.backend.agent.entity.AgentMacroKind.PRODUCT_FILES)))
            order by j.finishedAt""")
    List<AgentMacroJob> findUnfinishedFailures(UUID storeId, Collection<AgentMacroKind> kinds, Instant after);

    List<AgentMacroJob> findByStoreIdAndKindAndReferenceIsNullAndCreatedAtAfter(UUID storeId, AgentMacroKind kind,
            Instant after);

    /** Zlecenia danego rodzaju o tych odnośnikach (np. korekty po id faktury), żeby automat nie zlecił ich drugi raz. */
    List<AgentMacroJob> findByStoreIdAndKindAndReferenceIn(UUID storeId, AgentMacroKind kind,
            Collection<String> references);
}
