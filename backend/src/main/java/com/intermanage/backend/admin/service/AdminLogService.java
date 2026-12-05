package com.intermanage.backend.admin.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.admin.component.BackendLogTail;
import com.intermanage.backend.admin.dto.AdminLogPage;
import com.intermanage.backend.admin.dto.LogTailResponse;
import com.intermanage.backend.admin.dto.LoginLogResponse;
import com.intermanage.backend.admin.dto.RequestLogResponse;
import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.admin.entity.RequestLogEntry;
import com.intermanage.backend.admin.mapper.AdminLogMapper;
import com.intermanage.backend.admin.repository.LoginLogRepository;
import com.intermanage.backend.admin.repository.RequestLogRepository;
import com.intermanage.backend.common.component.StoreTime;

import jakarta.persistence.criteria.Predicate;

/** Logi panelu administratora: żądania, logowania, ogon logu backendu i czyszczenie starych wpisów. */
@Service
public class AdminLogService {

    private static final Logger log = LoggerFactory.getLogger(AdminLogService.class);
    private static final int PAGE_SIZE = 100;
    private static final int TAIL_LIMIT = 1_000;
    private static final int SLOW_MS = 2_000;
    private static final Sort NEWEST = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id"));

    /** Filtr statusu żądań. */
    public enum StatusFilter {
        ALL, ERRORS, DENIED, LIMITED, SERVER, SLOW
    }

    /** Filtr wyniku logowań. */
    public enum ResultFilter {
        ALL, FAILED, SUCCESS
    }

    public record RequestQuery(Instant beforeAt, UUID beforeId, String query, StatusFilter status, UUID userId,
            UUID storeId, String ip, LocalDate from, LocalDate to) {
    }

    public record LoginQuery(Instant beforeAt, UUID beforeId, String query, ResultFilter result,
            LoginChannel channel, String ip, LocalDate from, LocalDate to) {
    }

    private final RequestLogRepository requests;
    private final LoginLogRepository logins;
    private final AdminLogMapper mapper;
    private final BackendLogTail tail;
    private final Duration requestRetention;
    private final Duration loginRetention;

    public AdminLogService(RequestLogRepository requests, LoginLogRepository logins, AdminLogMapper mapper,
            BackendLogTail tail,
            @Value("${app.admin.logs.request-retention:P30D}") Duration requestRetention,
            @Value("${app.admin.logs.login-retention:P365D}") Duration loginRetention) {
        this.requests = requests;
        this.logins = logins;
        this.mapper = mapper;
        this.tail = tail;
        this.requestRetention = requestRetention;
        this.loginRetention = loginRetention;
    }

    @Transactional(readOnly = true)
    public AdminLogPage<RequestLogResponse> requests(RequestQuery query) {
        Specification<RequestLogEntry> spec = Specification.allOf(
                before(query.beforeAt(), query.beforeId()),
                between(query.from(), query.to()),
                status(query.status()),
                equal("userId", query.userId()),
                equal("storeId", query.storeId()),
                equal("ip", blankToNull(query.ip())),
                matching(query.query(), "path", "query", "body", "ip", "username"));
        List<RequestLogEntry> found = requests.findBy(spec, q -> q.sortBy(NEWEST).limit(PAGE_SIZE + 1).all());
        boolean hasMore = found.size() > PAGE_SIZE;
        return new AdminLogPage<>((hasMore ? found.subList(0, PAGE_SIZE) : found).stream()
                .map(mapper::toResponse).toList(), hasMore);
    }

    @Transactional(readOnly = true)
    public AdminLogPage<LoginLogResponse> logins(LoginQuery query) {
        Specification<LoginLogEntry> spec = Specification.allOf(
                before(query.beforeAt(), query.beforeId()),
                between(query.from(), query.to()),
                result(query.result()),
                equal("channel", query.channel()),
                equal("ip", blankToNull(query.ip())),
                matching(query.query(), "username", "ip"));
        List<LoginLogEntry> found = logins.findBy(spec, q -> q.sortBy(NEWEST).limit(PAGE_SIZE + 1).all());
        boolean hasMore = found.size() > PAGE_SIZE;
        return new AdminLogPage<>((hasMore ? found.subList(0, PAGE_SIZE) : found).stream()
                .map(mapper::toResponse).toList(), hasMore);
    }

    /** Wpisy logu backendu nowsze niż {@code afterId}; po restarcie backendu (większe id) od początku ogona. */
    public LogTailResponse tail(long afterId) {
        long next = tail.nextId();
        long after = afterId >= next ? 0 : afterId;
        return new LogTailResponse(tail.after(after, TAIL_LIMIT), next, tail.startedAt());
    }

    /** Co noc: żądania starsze niż {@code app.admin.logs.request-retention}, logowania niż {@code login-retention}. */
    @Scheduled(cron = "${app.admin.logs.cleanup-cron:0 40 3 * * *}", zone = "Europe/Warsaw")
    @Transactional
    public void cleanUp() {
        Instant now = Instant.now();
        int oldRequests = requests.deleteOlderThan(now.minus(requestRetention));
        int oldLogins = logins.deleteOlderThan(now.minus(loginRetention));
        if (oldRequests > 0 || oldLogins > 0) {
            log.info("Logi panelu: usunięto {} starych żądań i {} logowań", oldRequests, oldLogins);
        }
    }

    private static <T> Specification<T> before(Instant at, UUID id) {
        return (root, query, cb) -> at == null || id == null ? null : cb.or(
                cb.lessThan(root.get("occurredAt"), at),
                cb.and(cb.equal(root.get("occurredAt"), at), cb.lessThan(root.get("id"), id)));
    }

    /** Dni czasu sklepu, włącznie. */
    private static <T> Specification<T> between(LocalDate from, LocalDate to) {
        return (root, query, cb) -> {
            Predicate after = from == null ? null : cb.greaterThanOrEqualTo(root.get("occurredAt"),
                    from.atStartOfDay(StoreTime.ZONE).toInstant());
            Predicate until = to == null ? null : cb.lessThan(root.get("occurredAt"),
                    to.plusDays(1).atStartOfDay(StoreTime.ZONE).toInstant());
            if (after == null) {
                return until;
            }
            return until == null ? after : cb.and(after, until);
        };
    }

    private static <T> Specification<T> equal(String field, Object value) {
        return (root, query, cb) -> value == null ? null : cb.equal(root.get(field), value);
    }

    private static Specification<RequestLogEntry> status(StatusFilter filter) {
        return (root, query, cb) -> switch (filter == null ? StatusFilter.ALL : filter) {
            case ALL -> null;
            case ERRORS -> cb.greaterThanOrEqualTo(root.get("status"), 400);
            case DENIED -> root.get("status").in(401, 403);
            case LIMITED -> cb.equal(root.get("status"), 429);
            case SERVER -> cb.greaterThanOrEqualTo(root.get("status"), 500);
            case SLOW -> cb.greaterThanOrEqualTo(root.get("durationMs"), SLOW_MS);
        };
    }

    private static Specification<LoginLogEntry> result(ResultFilter filter) {
        return (root, query, cb) -> switch (filter == null ? ResultFilter.ALL : filter) {
            case ALL -> null;
            case SUCCESS -> cb.equal(root.get("result"), LoginResult.SUCCESS);
            case FAILED -> cb.notEqual(root.get("result"), LoginResult.SUCCESS);
        };
    }

    /** Każde słowo jako fragment któregoś z pól, bez wielkości liter. */
    private static <T> Specification<T> matching(String text, String... fields) {
        return (root, query, cb) -> {
            if (text == null || text.isBlank()) {
                return null;
            }
            return cb.and(Arrays.stream(text.trim().toLowerCase().split("\\s+"))
                    .map(word -> "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
                    .map(pattern -> cb.or(Arrays.stream(fields)
                            .map(field -> cb.like(cb.lower(root.get(field)), pattern, '\\'))
                            .toArray(Predicate[]::new)))
                    .toArray(Predicate[]::new));
        };
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
