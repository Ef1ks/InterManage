package com.intermanage.backend.admin.controller;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.admin.dto.AdminLogPage;
import com.intermanage.backend.admin.dto.BackgroundJobResponse;
import com.intermanage.backend.admin.dto.LogTailResponse;
import com.intermanage.backend.admin.dto.LoginLogResponse;
import com.intermanage.backend.admin.dto.RequestLogResponse;
import com.intermanage.backend.admin.dto.ServerStatusResponse;
import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.service.AdminLogService;
import com.intermanage.backend.admin.service.AdminServerService;

/**
 * Logi i stan aplikacji w panelu administratora: żądania, logowania, log backendu na żywo, zadania w tle, serwer i
 * baza. Tylko z sesją panelu ({@code AdminSession.AUTHORITY}, reguła {@code /api/admin/**} w SecurityConfig).
 */
@RestController
@RequestMapping("/api/admin")
public class AdminMonitorController {

    private final AdminLogService logs;
    private final AdminServerService server;

    public AdminMonitorController(AdminLogService logs, AdminServerService server) {
        this.logs = logs;
        this.server = server;
    }

    @GetMapping("/requests")
    public AdminLogPage<RequestLogResponse> requests(
            @RequestParam(required = false) Instant beforeAt,
            @RequestParam(required = false) UUID beforeId,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) AdminLogService.StatusFilter status,
            @RequestParam(required = false) AdminLogService.OriginFilter origin,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID storeId,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return logs.requests(new AdminLogService.RequestQuery(beforeAt, beforeId, query, status, origin, userId,
                storeId, ip, from, to));
    }

    @GetMapping("/logins")
    public AdminLogPage<LoginLogResponse> logins(
            @RequestParam(required = false) Instant beforeAt,
            @RequestParam(required = false) UUID beforeId,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) AdminLogService.ResultFilter result,
            @RequestParam(required = false) LoginChannel channel,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return logs.logins(new AdminLogService.LoginQuery(beforeAt, beforeId, query, result, channel, ip, from, to));
    }

    /** Log backendu na żywo: panel pyta co kilka sekund o wpisy nowsze niż ostatni, który ma. */
    @GetMapping("/logs")
    public LogTailResponse logTail(@RequestParam(defaultValue = "0") long after) {
        return logs.tail(after);
    }

    @GetMapping("/jobs")
    public List<BackgroundJobResponse> jobs() {
        return server.jobs();
    }

    @GetMapping("/server")
    public ServerStatusResponse server() {
        return server.status();
    }
}
