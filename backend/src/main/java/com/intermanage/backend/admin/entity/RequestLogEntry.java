package com.intermanage.backend.admin.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.intermanage.backend.admin.component.RequestLogContent;
import com.intermanage.backend.common.component.UuidV7;

/** Jedno żądanie do API w logach panelu administratora. Wiersz się nie zmienia. */
@Entity
@Immutable
@Table(name = "admin_requests")
public class RequestLogEntry implements Persistable<UUID> {

    private static final int PATH_LENGTH = 500;
    private static final int USER_AGENT_LENGTH = 300;
    private static final int ROUTE_LENGTH = 300;

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(nullable = false, updatable = false, length = 10)
    private String method;

    @Column(nullable = false, updatable = false, length = PATH_LENGTH)
    private String path;

    @Column(nullable = false, updatable = false)
    private int status;

    @Column(name = "duration_ms", nullable = false, updatable = false)
    private int durationMs;

    @Column(updatable = false, length = 64)
    private String ip;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(updatable = false, length = 150)
    private String username;

    @Column(name = "store_id", updatable = false)
    private UUID storeId;

    @Column(name = "user_agent", updatable = false, length = USER_AGENT_LENGTH)
    private String userAgent;

    @Column(updatable = false, length = RequestLogContent.QUERY_LENGTH)
    private String query;

    @Column(updatable = false, columnDefinition = "text")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 10)
    private RequestOrigin origin;

    @Column(updatable = false, length = ROUTE_LENGTH)
    private String route;

    protected RequestLogEntry() {
    }

    public RequestLogEntry(Instant occurredAt, String method, String path, int status, int durationMs, String ip,
            UUID userId, String username, UUID storeId, String userAgent, String query, String body) {
        this(occurredAt, method, path, status, durationMs, ip, userId, username, storeId, userAgent, query, body,
                null, null);
    }

    public RequestLogEntry(Instant occurredAt, String method, String path, int status, int durationMs, String ip,
            UUID userId, String username, UUID storeId, String userAgent, String query, String body,
            RequestOrigin origin, String route) {
        this.origin = origin;
        this.route = LogText.cut(route, ROUTE_LENGTH);
        this.id = UuidV7.at(occurredAt);
        this.occurredAt = occurredAt;
        this.method = LogText.cut(method, 10);
        this.path = LogText.cut(path, PATH_LENGTH);
        this.status = status;
        this.durationMs = durationMs;
        this.ip = LogText.cut(ip, 64);
        this.userId = userId;
        this.username = LogText.cut(username, 150);
        this.storeId = storeId;
        this.userAgent = LogText.cut(userAgent, USER_AGENT_LENGTH);
        this.query = LogText.cut(query, RequestLogContent.QUERY_LENGTH);
        this.body = LogText.cut(body, RequestLogContent.BODY_LENGTH);
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** Zawsze nowy: zapis bez SELECT-a przed INSERT-em. */
    @Override
    public boolean isNew() {
        return true;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getMethod() {
        return method;
    }

    public String getPath() {
        return path;
    }

    public int getStatus() {
        return status;
    }

    public int getDurationMs() {
        return durationMs;
    }

    public String getIp() {
        return ip;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getUserAgent() {
        return userAgent;
    }

    /** Parametry z adresu po {@code ?}, bez sekretów. */
    public String getQuery() {
        return query;
    }

    /** Treść żądania zmieniającego dane, bez sekretów i skrócona. */
    public String getBody() {
        return body;
    }

    /** Kto wywołał żądanie; {@code null}, gdy program tego nie podał (i przy wpisach sprzed V268). */
    public RequestOrigin getOrigin() {
        return origin;
    }

    /** Wzorzec ścieżki z kontrolera, np. {@code /api/stores/{storeId}/ksef}; {@code null} przed kontrolerem. */
    public String getRoute() {
        return route;
    }
}
