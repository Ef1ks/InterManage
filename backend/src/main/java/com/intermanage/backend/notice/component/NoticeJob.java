package com.intermanage.backend.notice.component;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.intermanage.backend.notice.service.NoticeService;

/**
 * Co minutę: wiadomości na czacie o sprawach do załatwienia. Tylko na produkcji ({@code app.chat-notices.enabled}, w
 * deploy/docker-compose.yml), żeby lokalny backend nie pisał do pracowników.
 */
@Component
public class NoticeJob {

    private final NoticeService notices;
    private final boolean enabled;

    public NoticeJob(NoticeService notices, @Value("${app.chat-notices.enabled}") boolean enabled) {
        this.notices = notices;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void run() {
        if (enabled) {
            notices.run(Instant.now());
        }
    }
}
