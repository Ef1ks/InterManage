package com.intermanage.backend.admin.service;

import java.io.File;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.config.TaskExecutionOutcome;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.admin.component.AdminLogBuffer;
import com.intermanage.backend.admin.component.BackendLogTail;
import com.intermanage.backend.admin.component.ScheduledJobMonitor;
import com.intermanage.backend.admin.dto.BackgroundJobResponse;
import com.intermanage.backend.admin.dto.ServerStatusResponse;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** Stan serwera, bazy i zadań w tle dla panelu administratora. */
@Service
public class AdminServerService {

    private static final String APP_PACKAGE = "com.intermanage.backend.";
    private static final Map<String, String> MODULES = Map.ofEntries(
            Map.entry("ksef", "Faktury KSeF"), Map.entry("mea", "MEA"), Map.entry("backup", "Kopia zapasowa"),
            Map.entry("mail", "Maile"), Map.entry("agent", "Agent sklepu"), Map.entry("cash", "Raport kasowy"),
            Map.entry("document", "Dokumenty"), Map.entry("basedelivery", "Dostawa z bazy"),
            Map.entry("cadtop", "Cadencier i TOP"), Map.entry("staff", "Czas pracy"),
            Map.entry("common", "Wspólne"), Map.entry("admin", "Panel administratora"),
            Map.entry("activity", "Dziennik sklepu"), Map.entry("push", "Powiadomienia"));

    @PersistenceContext
    private EntityManager entityManager;

    private final ObjectProvider<ScheduledTaskHolder> taskHolders;
    private final ScheduledJobMonitor monitor;
    private final DataSource dataSource;
    private final AdminLogBuffer logBuffer;
    private final BackendLogTail tail;
    private final String version;

    public AdminServerService(ObjectProvider<ScheduledTaskHolder> taskHolders, ScheduledJobMonitor monitor,
            DataSource dataSource, AdminLogBuffer logBuffer, BackendLogTail tail,
            @Value("${app.version:dev}") String version) {
        this.taskHolders = taskHolders;
        this.monitor = monitor;
        this.dataSource = dataSource;
        this.logBuffer = logBuffer;
        this.tail = tail;
        this.version = version;
    }

    /** Zadania w tle zarejestrowane w Springu, z ostatnim wykonaniem, następnym terminem i licznikami od startu. */
    public List<BackgroundJobResponse> jobs() {
        List<BackgroundJobResponse> jobs = new ArrayList<>();
        taskHolders.orderedStream().forEach(holder -> holder.getScheduledTasks().forEach(scheduled -> {
            BackgroundJobResponse job = job(scheduled);
            if (job != null) {
                jobs.add(job);
            }
        }));
        jobs.sort(Comparator.comparing(BackgroundJobResponse::module).thenComparing(BackgroundJobResponse::key));
        return jobs;
    }

    private BackgroundJobResponse job(ScheduledTask scheduled) {
        Task task = scheduled.getTask();
        // Spring opakowuje metodę @Scheduled we własny licznik wykonań; jego opis to opis metody: Klasa.metoda.
        String described = task.getRunnable().toString();
        int dot = described.lastIndexOf('.');
        if (dot <= 0 || !described.startsWith(APP_PACKAGE)) {
            return null;
        }
        String key = ScheduledJobMonitor.key(described.substring(0, dot), described.substring(dot + 1));
        String className = key.substring(0, key.lastIndexOf('.'));
        String method = key.substring(key.lastIndexOf('.') + 1);
        TaskExecutionOutcome outcome = task.getLastExecutionOutcome();
        ScheduledJobMonitor.Snapshot stats = monitor.of(key);
        Throwable outcomeError = outcome.throwable();
        return new BackgroundJobResponse(key, module(className), method,
                className.substring(className.lastIndexOf('.') + 1),
                schedule(task), scheduled.nextExecution(), outcome.executionTime(), outcome.status().name(),
                outcomeError == null ? null : outcomeError.getClass().getSimpleName()
                        + (outcomeError.getMessage() == null ? "" : ": " + outcomeError.getMessage()),
                stats == null ? 0 : stats.runs(), stats == null ? 0 : stats.failures(),
                stats == null ? null : stats.lastDurationMs(), stats == null ? null : stats.maxDurationMs(),
                stats == null ? null : stats.lastFailureAt(), stats == null ? null : stats.lastError());
    }

    private static String module(String name) {
        if (!name.startsWith(APP_PACKAGE)) {
            return "Inne";
        }
        String segment = name.substring(APP_PACKAGE.length()).split("\\.")[0];
        return MODULES.getOrDefault(segment, segment);
    }

    static String schedule(Task task) {
        if (task instanceof CronTask cron) {
            return "cron " + cron.getExpression();
        }
        if (task instanceof IntervalTask interval) {
            String every = duration(interval.getIntervalDuration());
            return task instanceof FixedRateTask ? "co " + every : every + " po poprzednim";
        }
        return "inny harmonogram";
    }

    private static String duration(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds < 60) {
            return seconds + " s";
        }
        if (seconds % 3600 == 0) {
            return seconds / 3600 + " h";
        }
        return seconds % 60 == 0 ? seconds / 60 + " min" : seconds / 60 + " min " + seconds % 60 + " s";
    }

    @Transactional(readOnly = true)
    public ServerStatusResponse status() {
        return new ServerStatusResponse(app(), jvm(), disk(), pool(), database(),
                new ServerStatusResponse.Logs(logBuffer.dropped(), tail.nextId()));
    }

    private ServerStatusResponse.App app() {
        Instant started = Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime());
        String hostname;
        try {
            hostname = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            hostname = null;
        }
        return new ServerStatusResponse.App(version, started, Duration.between(started, Instant.now()).toSeconds(),
                Runtime.version().toString(), hostname);
    }

    private static ServerStatusResponse.Jvm jvm() {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long gcCount = 0;
        long gcTime = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount());
            gcTime += Math.max(0, gc.getCollectionTime());
        }
        Double processCpu = null;
        Double systemCpu = null;
        Long memoryTotal = null;
        Long memoryFree = null;
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            processCpu = fraction(os.getProcessCpuLoad());
            systemCpu = fraction(os.getCpuLoad());
            memoryTotal = os.getTotalMemorySize();
            memoryFree = os.getFreeMemorySize();
        }
        double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
        return new ServerStatusResponse.Jvm(Runtime.getRuntime().availableProcessors(), processCpu, systemCpu,
                load < 0 ? null : load, memory.getHeapMemoryUsage().getUsed(),
                memory.getHeapMemoryUsage().getCommitted(), memory.getHeapMemoryUsage().getMax(),
                memory.getNonHeapMemoryUsage().getUsed(), threads.getThreadCount(), threads.getPeakThreadCount(),
                gcCount, gcTime, memoryTotal, memoryFree);
    }

    private static Double fraction(double value) {
        return value < 0 || Double.isNaN(value) ? null : value;
    }

    private static ServerStatusResponse.Disk disk() {
        File dir = new File(".").getAbsoluteFile();
        return new ServerStatusResponse.Disk(dir.getPath(), dir.getTotalSpace(), dir.getUsableSpace());
    }

    private ServerStatusResponse.Pool pool() {
        try {
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
                HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
                if (pool != null) {
                    return new ServerStatusResponse.Pool(pool.getActiveConnections(), pool.getIdleConnections(),
                            pool.getTotalConnections(), pool.getThreadsAwaitingConnection(),
                            hikari.getMaximumPoolSize());
                }
            }
        } catch (java.sql.SQLException e) {
            // Brak puli Hikari: pola puste.
        }
        return new ServerStatusResponse.Pool(null, null, null, null, null);
    }

    /** Zapytania tylko do odczytu, z limitem czasu, żeby wolna baza nie zawiesiła strony. */
    private ServerStatusResponse.Database database() {
        entityManager.createNativeQuery("select set_config('statement_timeout', '5000', true)").getSingleResult();
        String dbVersion = (String) entityManager.createNativeQuery("select version()").getSingleResult();
        long size = ((Number) entityManager.createNativeQuery("select pg_database_size(current_database())")
                .getSingleResult()).longValue();
        List<ServerStatusResponse.Count> connections = rows("""
                select coalesce(state, 'bez stanu'), count(*) from pg_stat_activity
                where datname = current_database() group by 1 order by 2 desc""").stream()
                .map(row -> new ServerStatusResponse.Count((String) row[0], ((Number) row[1]).longValue()))
                .toList();
        List<ServerStatusResponse.Query> longQueries = rows("""
                select pid, coalesce(state, ''), extract(epoch from now() - query_start)::bigint,
                       coalesce(application_name, ''), left(query, 400)
                from pg_stat_activity
                where datname = current_database() and pid <> pg_backend_pid() and state <> 'idle'
                  and query_start < now() - interval '5 seconds'
                order by query_start limit 10""").stream()
                .map(row -> new ServerStatusResponse.Query(((Number) row[0]).intValue(), (String) row[1],
                        ((Number) row[2]).longValue(), (String) row[3], (String) row[4]))
                .toList();
        List<ServerStatusResponse.Table> tables = rows("""
                select c.relname, pg_total_relation_size(c.oid), greatest(c.reltuples, 0)::bigint
                from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where c.relkind = 'r' and n.nspname = 'public'
                order by 2 desc limit 15""").stream()
                .map(row -> new ServerStatusResponse.Table((String) row[0], ((Number) row[1]).longValue(),
                        ((Number) row[2]).longValue()))
                .toList();
        return new ServerStatusResponse.Database(dbVersion, size, connections, longQueries, tables);
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(String sql) {
        return entityManager.createNativeQuery(sql).getResultList();
    }
}
