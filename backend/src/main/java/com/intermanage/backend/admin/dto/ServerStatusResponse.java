package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.List;

/** Stan backendu, maszyny (kontenera) i bazy dla panelu administratora. Bajty jako liczby, front formatuje. */
public record ServerStatusResponse(App app, Jvm jvm, Disk disk, Pool pool, Database database, Logs logs) {

    public record App(String version, Instant startedAt, long uptimeSeconds, String javaVersion, String hostname) {
    }

    public record Jvm(int processors, Double processCpu, Double systemCpu, Double systemLoad, long heapUsed,
            long heapCommitted, long heapMax, long nonHeapUsed, int threads, int peakThreads, long gcCount,
            long gcTimeMs, Long systemMemoryTotal, Long systemMemoryFree) {
    }

    public record Disk(String path, long total, long free) {
    }

    /** Pula połączeń z bazą (Hikari); {@code null} pola, gdy pula jeszcze nie wystartowała. */
    public record Pool(Integer active, Integer idle, Integer total, Integer waiting, Integer max) {
    }

    public record Database(String version, long sizeBytes, List<Count> connections, List<Query> longQueries,
            List<Table> tables) {
    }

    public record Count(String state, long count) {
    }

    /** Zapytanie trwające dłużej niż kilka sekund. */
    public record Query(int pid, String state, long seconds, String application, String query) {
    }

    public record Table(String name, long totalBytes, long rows) {
    }

    /** Kolejka logów panelu: ile czeka i ile przepadło od startu. */
    public record Logs(long dropped, long tailNextId) {
    }
}
