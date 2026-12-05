package com.intermanage.backend.admin.component;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.RequestLogEntry;
import com.intermanage.backend.admin.repository.LoginLogRepository;
import com.intermanage.backend.admin.repository.RequestLogRepository;

/** Zapis paczki wpisów w jednej transakcji (osobny bean, żeby {@code @Transactional} działało z bufora). */
@Component
public class AdminLogWriter {

    private final RequestLogRepository requests;
    private final LoginLogRepository logins;

    public AdminLogWriter(RequestLogRepository requests, LoginLogRepository logins) {
        this.requests = requests;
        this.logins = logins;
    }

    @Transactional
    public void save(List<RequestLogEntry> requestBatch, List<LoginLogEntry> loginBatch) {
        requests.saveAll(requestBatch);
        logins.saveAll(loginBatch);
    }
}
