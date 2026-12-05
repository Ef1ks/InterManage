package com.intermanage.backend.admin.component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.intermanage.backend.admin.dto.BackgroundJobResponse;
import com.intermanage.backend.admin.dto.ServerStatusResponse;
import com.intermanage.backend.admin.entity.AlertRule;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.admin.repository.KeyCount;
import com.intermanage.backend.admin.repository.LoginFailures;
import com.intermanage.backend.admin.repository.LoginLogRepository;
import com.intermanage.backend.admin.repository.RequestLogRepository;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;

/**
 * Reguły wykrywania nieprawidłowości ({@link AlertRule}) na logach żądań i logowań, ogonie logu backendu, zadaniach w
 * tle i stanie serwera. Każde sprawdzenie zwraca listę wykryć; o alertach (nowy, odświeżony, mail) decyduje
 * {@code AdminAlertService}. Część reguł potrzebuje kilku sprawdzeń z rzędu, więc liczniki są w pamięci (po restarcie
 * liczą od nowa).
 */
@Component
public class AlertDetector {

    private static final Logger log = LoggerFactory.getLogger(AlertDetector.class);
    private static final int SLOW_MS = 5_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d.MM HH:mm").withZone(StoreTime.ZONE);
    private static final Duration JOB_RUNNING_TOO_LONG = Duration.ofHours(1);
    private static final Duration JOB_LATE = Duration.ofMinutes(15);
    private static final int MEMORY_STREAK = 5;
    private static final Set<LoginResult> PANEL_ATTEMPTS = EnumSet.of(LoginResult.BAD_CODE,
            LoginResult.CODE_BLOCKED, LoginResult.NOT_OWNER);

    private final RequestLogRepository requests;
    private final LoginLogRepository logins;
    private final AppUserRepository users;
    private final BackendLogTail tail;

    private Instant lastCheck;
    private int memoryStreak;
    private int poolStreak;
    private long lastDropped;

    public AlertDetector(RequestLogRepository requests, LoginLogRepository logins, AppUserRepository users,
            BackendLogTail tail) {
        this.requests = requests;
        this.logins = logins;
        this.users = users;
        this.tail = tail;
    }

    /**
     * Wszystkie reguły naraz. Zadania i stan serwera podaje wywołujący (żeby moduł logów nie zależał od usług panelu).
     * Błąd jednej reguły nie zatrzymuje pozostałych.
     */
    public synchronized List<AlertFinding> detect(Instant now, Supplier<List<BackgroundJobResponse>> jobs,
            Supplier<ServerStatusResponse> server) {
        Instant since = lastCheck == null ? now.minus(Duration.ofMinutes(2)) : lastCheck;
        lastCheck = now;
        List<AlertFinding> found = new ArrayList<>();
        run(found, "logowania", () -> logins(now, since));
        run(found, "żądania", () -> requests(now));
        run(found, "log backendu", () -> errorLogs(now));
        run(found, "zadania w tle", () -> jobs(now, jobs.get()));
        run(found, "serwer", () -> server(server.get()));
        return found;
    }

    private static void run(List<AlertFinding> found, String area, Supplier<List<AlertFinding>> rule) {
        try {
            found.addAll(rule.get());
        } catch (RuntimeException e) {
            log.warn("Wykrywanie nieprawidłowości ({}) nie powiodło się: {}", area, e.getMessage());
        }
    }

    private List<AlertFinding> logins(Instant now, Instant since) {
        List<AlertFinding> found = new ArrayList<>();
        AlertRule byIp = AlertRule.LOGIN_FAILURES_IP;
        for (KeyCount row : logins.failuresByIp(now.minus(byIp.window()), byIp.threshold())) {
            found.add(new AlertFinding(byIp, row.getKey(),
                    row.getCount() + " nieudanych logowań z adresu " + row.getKey() + " w " + minutes(byIp),
                    "Ktoś z tego adresu próbuje zgadywać hasła. Sprawdź, na jakie loginy, i czy adres jest znany "
                            + "(sklep, biuro).",
                    "/logowania?ip=" + url(row.getKey()) + "&wynik=FAILED"));
        }
        AlertRule byAccount = AlertRule.LOGIN_FAILURES_ACCOUNT;
        for (LoginFailures row : logins.failuresByUsername(now.minus(byAccount.window()), byAccount.threshold())) {
            found.add(new AlertFinding(byAccount, row.getKey(),
                    row.getCount() + " nieudanych logowań na login „" + row.getKey() + "” w " + minutes(byAccount),
                    "Prób z różnych adresów IP: " + row.getAddresses() + ". Jeśli to nie właściciel konta, zmień mu "
                            + "hasło.",
                    "/logowania?szukaj=" + url(row.getKey())));
        }
        AlertRule panel = AlertRule.ADMIN_PANEL_ATTEMPT;
        for (LoginLogEntry entry : logins.findByOccurredAtGreaterThanEqualAndResultInOrderByOccurredAt(
                now.minus(panel.window()), PANEL_ATTEMPTS)) {
            String reason = switch (entry.getResult()) {
                case NOT_OWNER -> "dobre hasło do panelu z konta bez roli właściciela";
                case CODE_BLOCKED -> "za dużo błędnych kodów, konto czeka";
                default -> "błędny kod z aplikacji po dobrym haśle";
            };
            found.add(new AlertFinding(panel, entry.getUsername().toLowerCase(),
                    "Próba wejścia do panelu administratora: " + entry.getUsername(),
                    "Ostatnio " + reason + ", z adresu " + nullToDash(entry.getIp()) + ". Kto wpisał kod, znał "
                            + "hasło: jeśli to nie Ty, zmień hasło tego konta.",
                    "/logowania?szukaj=" + url(entry.getUsername())));
        }
        List<UUID> owners = users.findActiveOwnerIds();
        if (!owners.isEmpty()) {
            Set<String> seen = new HashSet<>();
            for (LoginLogEntry entry : logins.findByOccurredAtGreaterThanEqualAndResultAndUserIdInOrderByOccurredAt(
                    since, LoginResult.SUCCESS, owners)) {
                String key = entry.getUserId() + "@" + entry.getIp();
                if (entry.getIp() == null || !seen.add(key)
                        || !logins.existsByUserIdAndResultAndOccurredAtBefore(entry.getUserId(), LoginResult.SUCCESS,
                                entry.getOccurredAt())
                        || logins.existsByUserIdAndIpAndResultAndOccurredAtBefore(entry.getUserId(), entry.getIp(),
                                LoginResult.SUCCESS, entry.getOccurredAt())) {
                    continue;
                }
                found.add(new AlertFinding(AlertRule.OWNER_NEW_ADDRESS,
                        entry.getUsername().toLowerCase() + "@" + entry.getIp(),
                        "Właściciel " + entry.getUsername() + " zalogował się z nowego adresu " + entry.getIp(),
                        "To konto nie logowało się wcześniej z tego adresu. Jeśli to Ty (nowa sieć, telefon), oznacz "
                                + "jako sprawdzone.",
                        "/logowania?ip=" + url(entry.getIp())));
            }
        }
        return found;
    }

    private List<AlertFinding> requests(Instant now) {
        List<AlertFinding> found = new ArrayList<>();
        AlertRule server = AlertRule.SERVER_ERRORS;
        long errors = requests.countByOccurredAtGreaterThanEqualAndStatusGreaterThanEqual(now.minus(server.window()),
                500);
        if (errors >= server.threshold()) {
            found.add(new AlertFinding(server, "", errors + " błędów serwera w " + minutes(server),
                    "Odpowiedzi 5xx: coś w backendzie nie działa. Szczegóły błędów są w logu.",
                    "/ruch?status=SERVER"));
        }
        perIp(found, now, AlertRule.ACCESS_DENIED, List.of(401, 403), " odmów dostępu dla adresu ",
                "Ktoś z tego adresu sięga tam, gdzie nie ma uprawnień albo logowania.", "DENIED");
        perIp(found, now, AlertRule.PATH_SCANNING, List.of(404), " odpowiedzi „nie znaleziono” dla adresu ",
                "Tak wygląda automatyczne skanowanie aplikacji w poszukiwaniu dziur.", "ERRORS");
        perIp(found, now, AlertRule.RATE_LIMITED, List.of(429), " odpowiedzi „za dużo zapytań” dla adresu ",
                "Adres przekroczył limit zapytań: może to program w sklepie w pętli, może atak.", "LIMITED");
        AlertRule slow = AlertRule.SLOW_REQUESTS;
        long slowCount = requests.countByOccurredAtGreaterThanEqualAndDurationMsGreaterThanEqual(
                now.minus(slow.window()), SLOW_MS);
        if (slowCount >= slow.threshold()) {
            found.add(new AlertFinding(slow, "", slowCount + " żądań dłuższych niż 5 s w " + minutes(slow),
                    "Backend albo baza odpowiadają wolno. Sprawdź stronę Serwer (pamięć, długie zapytania).",
                    "/ruch?status=SLOW"));
        }
        return found;
    }

    private void perIp(List<AlertFinding> found, Instant now, AlertRule rule, List<Integer> statuses, String what,
            String detail, String status) {
        for (KeyCount row : requests.countByIpWithStatus(now.minus(rule.window()), statuses, rule.threshold())) {
            found.add(new AlertFinding(rule, row.getKey(),
                    row.getCount() + what + row.getKey() + " w " + minutes(rule), detail,
                    "/ruch?ip=" + url(row.getKey()) + "&status=" + status));
        }
    }

    private List<AlertFinding> errorLogs(Instant now) {
        AlertRule rule = AlertRule.ERROR_LOGS;
        int errors = tail.count("ERROR", now.minus(rule.window()));
        if (errors < rule.threshold()) {
            return List.of();
        }
        return List.of(new AlertFinding(rule, "", errors + " błędów w logu backendu w " + minutes(rule),
                "Treść i stos błędów są w logu na żywo (filtr „Błędy”).", "/logi"));
    }

    private List<AlertFinding> jobs(Instant now, List<BackgroundJobResponse> jobs) {
        List<AlertFinding> found = new ArrayList<>();
        for (BackgroundJobResponse job : jobs) {
            String name = job.className() + "." + job.method();
            if ("ERROR".equals(job.lastStatus())) {
                found.add(new AlertFinding(AlertRule.JOB_FAILED, job.key(),
                        "Zadanie w tle z błędem: " + name + " (" + job.module() + ")",
                        job.lastStatusError() != null ? job.lastStatusError() : "Bez opisu błędu.", "/zadania-w-tle"));
            }
            boolean runningTooLong = "STARTED".equals(job.lastStatus()) && job.lastRunAt() != null
                    && job.lastRunAt().plus(JOB_RUNNING_TOO_LONG).isBefore(now);
            boolean late = !"STARTED".equals(job.lastStatus()) && job.nextRunAt() != null
                    && job.nextRunAt().plus(JOB_LATE).isBefore(now);
            if (runningTooLong || late) {
                found.add(new AlertFinding(AlertRule.JOB_STUCK, job.key(),
                        "Zadanie w tle stoi: " + name + " (" + job.module() + ")",
                        runningTooLong ? "Trwa od " + TIME.format(job.lastRunAt()) + ", dłużej niż godzinę."
                                : "Miało ruszyć " + TIME.format(job.nextRunAt()) + " i nie ruszyło: wątki zadań mogą być zajęte.",
                        "/zadania-w-tle"));
            }
        }
        return found;
    }

    private List<AlertFinding> server(ServerStatusResponse status) {
        List<AlertFinding> found = new ArrayList<>();
        ServerStatusResponse.Disk disk = status.disk();
        AlertRule diskRule = AlertRule.DISK_LOW;
        if (disk.total() > 0 && disk.free() * 100 < disk.total() * diskRule.threshold()) {
            found.add(new AlertFinding(diskRule, disk.path(),
                    "Mało miejsca na dysku: wolne " + disk.free() * 100 / disk.total() + "%",
                    "Gdy dysk się zapełni, backend przestanie zapisywać pliki i logi.", "/serwer"));
        }
        ServerStatusResponse.Jvm jvm = status.jvm();
        AlertRule memory = AlertRule.MEMORY_HIGH;
        boolean memoryHigh = jvm.heapMax() > 0 && jvm.heapUsed() * 100 > jvm.heapMax() * memory.threshold();
        memoryStreak = memoryHigh ? memoryStreak + 1 : 0;
        if (memoryStreak >= MEMORY_STREAK) {
            found.add(new AlertFinding(memory, "", "Sterta Javy zajęta w " + jvm.heapUsed() * 100 / jvm.heapMax()
                    + "% od kilku minut", "Backend może zwolnić albo paść z braku pamięci.", "/serwer"));
        }
        AlertRule pool = AlertRule.DB_POOL_EXHAUSTED;
        Integer waiting = status.pool().waiting();
        poolStreak = waiting != null && waiting > 0 ? poolStreak + 1 : 0;
        if (poolStreak >= pool.threshold()) {
            found.add(new AlertFinding(pool, "", waiting + " żądań czeka na połączenie z bazą",
                    "Wszystkie połączenia z bazą są zajęte od kilku minut: długie zapytania albo za mała pula.",
                    "/serwer"));
        }
        AlertRule longQuery = AlertRule.DB_LONG_QUERY;
        for (ServerStatusResponse.Query query : status.database().longQueries()) {
            if (query.seconds() >= longQuery.threshold()) {
                found.add(new AlertFinding(longQuery, String.valueOf(query.pid()),
                        "Zapytanie do bazy trwa " + query.seconds() / 60 + " min (proces " + query.pid() + ")",
                        query.query(), "/serwer"));
            }
        }
        long dropped = status.logs().dropped();
        if (dropped > lastDropped) {
            found.add(new AlertFinding(AlertRule.LOGS_DROPPED, "",
                    "Przepadło " + (dropped - lastDropped) + " wpisów logów żądań i logowań",
                    "Kolejka logów była pełna albo baza nie przyjęła zapisu. Od startu przepadło: " + dropped + ".",
                    "/serwer"));
        }
        lastDropped = dropped;
        return found;
    }

    private static String minutes(AlertRule rule) {
        long minutes = rule.window().toMinutes();
        return minutes + " min";
    }

    private static String url(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String nullToDash(String value) {
        return value == null ? "—" : value;
    }
}
