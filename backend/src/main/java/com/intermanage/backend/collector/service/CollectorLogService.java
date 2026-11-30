package com.intermanage.backend.collector.service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.collector.dto.CollectorLogResponse;
import com.intermanage.backend.collector.entity.CollectorLog;
import com.intermanage.backend.collector.mapper.CollectorLogMapper;
import com.intermanage.backend.collector.repository.CollectorLogRepository;
import com.intermanage.backend.collector.repository.StoreCollectorRepository;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.repository.StoreRepository;

/** Dzienniki kolektorów wysłane z urządzenia (Menu → Wyślij dziennik), do sprawdzenia problemu zdalnie. */
@Service
public class CollectorLogService {

    /** Dziennik na kolektorze ma najwyżej 64 kB; zapas na znaki wielobajtowe. */
    static final int MAX_BYTES = 256 * 1024;
    private static final int LISTED = 30;

    private final CollectorLogRepository logs;
    private final StoreCollectorRepository collectors;
    private final StoreRepository stores;
    private final CollectorLogMapper mapper;

    public CollectorLogService(CollectorLogRepository logs, StoreCollectorRepository collectors, StoreRepository stores,
            CollectorLogMapper mapper) {
        this.logs = logs;
        this.collectors = collectors;
        this.stores = stores;
        this.mapper = mapper;
    }

    @Transactional
    public void receive(CollectorContext collector, String programVersion, String content) {
        String text = content == null ? "" : content;
        int size = text.getBytes(StandardCharsets.UTF_8).length;
        if (size == 0) {
            throw ApiException.badRequest("Dziennik jest pusty");
        }
        if (size > MAX_BYTES) {
            throw ApiException.badRequest("Dziennik jest za duży");
        }
        String version = programVersion == null || programVersion.isBlank() ? null
                : programVersion.strip().substring(0, Math.min(50, programVersion.strip().length()));
        logs.save(new CollectorLog(stores.getReferenceById(collector.storeId()),
                collectors.getReferenceById(collector.collectorId()), version, text, size));
    }

    @Transactional(readOnly = true)
    public List<CollectorLogResponse> list(UUID storeId, UUID collectorId) {
        return logs.findEntries(storeId, collectorId, Limit.of(LISTED)).stream().map(mapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public CollectorLog get(UUID storeId, UUID collectorId, UUID logId) {
        return logs.findInStore(storeId, collectorId, logId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dziennika"));
    }
}
