package com.intermanage.backend.admin.service;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.admin.component.AlertDetector;
import com.intermanage.backend.admin.component.AlertFinding;
import com.intermanage.backend.admin.dto.AdminAlertResponse;
import com.intermanage.backend.admin.dto.AdminLogPage;
import com.intermanage.backend.admin.dto.AlertRuleResponse;
import com.intermanage.backend.admin.dto.AlertSummaryResponse;
import com.intermanage.backend.admin.entity.AdminAlert;
import com.intermanage.backend.admin.entity.AlertRule;
import com.intermanage.backend.admin.entity.AlertSeverity;
import com.intermanage.backend.admin.mapper.AdminAlertMapper;
import com.intermanage.backend.admin.repository.AdminAlertRepository;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mail.component.MailContent;
import com.intermanage.backend.mail.component.MailContent.Detail;
import com.intermanage.backend.mail.entity.MailKind;
import com.intermanage.backend.mail.service.MailService;

/**
 * Wykrywanie nieprawidłowości w panelu administratora: co minutę reguły ({@link AlertDetector}) i alerty z ich wykryć.
 * Jeden otwarty alert na regułę i przedmiot; kolejne wykrycia go odświeżają. Nowy poważny alert (HIGH) idzie mailem do
 * aktywnych właścicieli (najwyżej {@code MAILS_PER_HOUR} na godzinę). Sprawdzony alert da się przywrócić.
 */
@Service
public class AdminAlertService {

    private static final Logger log = LoggerFactory.getLogger(AdminAlertService.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAILS_PER_HOUR = 10;
    private static final DateTimeFormatter MAIL_TIME = DateTimeFormatter.ofPattern("d.MM.yyyy HH:mm")
            .withZone(StoreTime.ZONE);
    private static final Comparator<AdminAlert> OPEN_ORDER = Comparator
            .comparing((AdminAlert alert) -> alert.getSeverity().ordinal())
            .thenComparing(AdminAlert::getLastSeenAt, Comparator.reverseOrder());

    private final AdminAlertRepository alerts;
    private final AlertDetector detector;
    private final AdminServerService server;
    private final AdminAlertMapper mapper;
    private final AppUserRepository users;
    private final MailService mail;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final String adminUrl;
    private final Deque<Instant> mailsSent = new ArrayDeque<>();
    private volatile Instant lastCheckAt;

    public AdminAlertService(AdminAlertRepository alerts, AlertDetector detector, AdminServerService server,
            AdminAlertMapper mapper, AppUserRepository users, MailService mail, TransactionTemplate transaction,
            @Value("${app.admin.alerts.enabled:true}") boolean enabled,
            @Value("${app.admin-url}") String adminUrl) {
        this.alerts = alerts;
        this.detector = detector;
        this.server = server;
        this.mapper = mapper;
        this.users = users;
        this.mail = mail;
        this.transaction = transaction;
        this.enabled = enabled;
        this.adminUrl = adminUrl.replaceFirst("/+$", "");
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void scheduledCheck() {
        if (enabled) {
            check();
        }
    }

    /** Jedno sprawdzenie wszystkich reguł (co minutę, a z panelu „Sprawdź teraz”). */
    public AlertSummaryResponse check() {
        Instant now = Instant.now();
        List<AlertFinding> findings = detector.detect(now, server::jobs, server::status);
        transaction.executeWithoutResult(status -> findings.forEach(finding -> raise(finding, now)));
        lastCheckAt = now;
        return summary();
    }

    private void raise(AlertFinding finding, Instant now) {
        AdminAlert open = alerts.findByRuleAndSubjectAndResolvedAtIsNull(finding.rule(), finding.subject())
                .orElse(null);
        if (open != null) {
            open.seenAgain(finding.title(), finding.detail(), finding.link(), now);
            return;
        }
        if (alerts.existsByRuleAndSubjectAndResolvedAtAfter(finding.rule(), finding.subject(),
                now.minus(finding.rule().window()))) {
            return;
        }
        AdminAlert alert = alerts.save(new AdminAlert(finding.rule(), finding.subject(), finding.title(),
                finding.detail(), finding.link(), now));
        log.warn("Alert panelu administratora: {}", finding.title());
        if (alert.getSeverity() == AlertSeverity.HIGH && mailAllowed(now) && notifyOwners(alert) > 0) {
            alert.notified(now);
        }
    }

    private boolean mailAllowed(Instant now) {
        synchronized (mailsSent) {
            while (!mailsSent.isEmpty() && mailsSent.peekFirst().isBefore(now.minus(Duration.ofHours(1)))) {
                mailsSent.removeFirst();
            }
            if (mailsSent.size() >= MAILS_PER_HOUR) {
                return false;
            }
            mailsSent.addLast(now);
            return true;
        }
    }

    /** Ilu właścicielom (z adresem e-mail) poszedł mail. */
    private int notifyOwners(AdminAlert alert) {
        MailContent content = new MailContent()
                .heading(alert.getTitle())
                .paragraph(alert.getDetail() == null ? alert.getRule().description() : alert.getDetail())
                .details(new Detail("Reguła", alert.getRule().label()),
                        new Detail("Kiedy", MAIL_TIME.format(alert.getFirstSeenAt())),
                        new Detail("Co sprawdza", alert.getRule().description()))
                .button("Otwórz alerty w panelu", adminUrl + "/alerty")
                .note("Mail o kolejnych wykryciach tego samego alertu nie przyjdzie, dopóki nie oznaczysz go w panelu "
                        + "jako sprawdzony.");
        List<AppUser> owners = users.findActiveOwnersWithEmail();
        for (AppUser owner : owners) {
            mail.queue(MailKind.ADMIN_ALERT, owner.getEmail(), owner.getDisplayName(),
                    "Intermanage: " + alert.getTitle(), content);
        }
        return owners.size();
    }

    @Transactional(readOnly = true)
    public AlertSummaryResponse summary() {
        List<AdminAlert> open = alerts.findByResolvedAtIsNullOrderByLastSeenAtDesc();
        return new AlertSummaryResponse(open.size(),
                open.stream().filter(alert -> alert.getSeverity() == AlertSeverity.HIGH).count(), lastCheckAt,
                enabled);
    }

    /** Otwarte: wszystkie, od najpoważniejszych. */
    @Transactional(readOnly = true)
    public List<AdminAlertResponse> open() {
        return withNames(alerts.findByResolvedAtIsNullOrderByLastSeenAtDesc().stream().sorted(OPEN_ORDER).toList());
    }

    /** Sprawdzone: porcjami od ostatnio widzianych. */
    @Transactional(readOnly = true)
    public AdminLogPage<AdminAlertResponse> resolved(Instant beforeAt, UUID beforeId) {
        Specification<AdminAlert> spec = (root, query, cb) -> {
            var resolved = cb.isNotNull(root.get("resolvedAt"));
            if (beforeAt == null || beforeId == null) {
                return resolved;
            }
            return cb.and(resolved, cb.or(cb.lessThan(root.get("lastSeenAt"), beforeAt),
                    cb.and(cb.equal(root.get("lastSeenAt"), beforeAt), cb.lessThan(root.get("id"), beforeId))));
        };
        List<AdminAlert> found = alerts.findBy(spec, q -> q.sortBy(Sort.by(Sort.Order.desc("lastSeenAt"),
                Sort.Order.desc("id"))).limit(PAGE_SIZE + 1).all());
        boolean hasMore = found.size() > PAGE_SIZE;
        return new AdminLogPage<>(withNames(hasMore ? found.subList(0, PAGE_SIZE) : found), hasMore);
    }

    @Transactional
    public AdminAlertResponse resolve(UUID id, UUID by) {
        AdminAlert alert = find(id);
        if (alert.isOpen()) {
            alert.resolve(by, Instant.now());
        }
        return withNames(List.of(alert)).getFirst();
    }

    /** Wszystkie otwarte naraz (np. po sprawdzeniu serii alertów jednego zdarzenia). */
    @Transactional
    public int resolveAll(UUID by) {
        Instant now = Instant.now();
        List<AdminAlert> open = alerts.findByResolvedAtIsNullOrderByLastSeenAtDesc();
        open.forEach(alert -> alert.resolve(by, now));
        return open.size();
    }

    @Transactional
    public AdminAlertResponse reopen(UUID id) {
        AdminAlert alert = find(id);
        if (!alert.isOpen()) {
            if (alerts.findByRuleAndSubjectAndResolvedAtIsNull(alert.getRule(), alert.getSubject()).isPresent()) {
                throw ApiException.conflict("Ten sam alert jest już otwarty, przywracać nie trzeba.");
            }
            alert.reopen();
        }
        return withNames(List.of(alert)).getFirst();
    }

    public List<AlertRuleResponse> rules() {
        return Arrays.stream(AlertRule.values())
                .map(rule -> new AlertRuleResponse(rule, rule.label(), rule.description(), rule.severity()))
                .toList();
    }

    private AdminAlert find(UUID id) {
        return alerts.findById(id).orElseThrow(() -> ApiException.notFound("Nie ma takiego alertu."));
    }

    private List<AdminAlertResponse> withNames(List<AdminAlert> list) {
        Map<UUID, String> names = new HashMap<>();
        List<UUID> ids = list.stream().map(AdminAlert::getResolvedBy).filter(Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            users.findAllById(ids).forEach(user -> names.put(user.getId(), user.getDisplayName()));
        }
        return list.stream().map(alert -> mapper.toResponse(alert,
                alert.getResolvedBy() == null ? null : names.getOrDefault(alert.getResolvedBy(), "Konto usunięte")))
                .toList();
    }
}
