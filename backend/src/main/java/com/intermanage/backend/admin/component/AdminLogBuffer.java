package com.intermanage.backend.admin.component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.RequestLogEntry;

/**
 * Kolejka w pamięci dla logów panelu (żądania i logowania): żądanie tylko wkłada wpis, a wirtualny wątek zapisuje paczki
 * do bazy, więc log nie spowalnia odpowiedzi. Przy pełnej kolejce albo niedostępnej bazie wpisy przepadają (z licznikiem
 * i ostrzeżeniem w logu co najwyżej raz na minutę): to dane techniczne, a nie mogą blokować pracy sklepu.
 */
@Component
public class AdminLogBuffer implements SmartInitializingSingleton, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AdminLogBuffer.class);
    private static final int BATCH = 500;
    private static final Duration WARN_EVERY = Duration.ofMinutes(1);

    private final AdminLogWriter writer;
    private final boolean enabled;
    private final BlockingQueue<RequestLogEntry> requests;
    private final BlockingQueue<LoginLogEntry> logins;
    private final ReentrantLock flushLock = new ReentrantLock();
    private final AtomicLong dropped = new AtomicLong();
    private volatile Instant lastWarning = Instant.EPOCH;
    private volatile boolean running;
    private Thread worker;

    public AdminLogBuffer(AdminLogWriter writer,
            @Value("${app.admin.logs.enabled:true}") boolean enabled,
            @Value("${app.admin.logs.queue-size:20000}") int queueSize) {
        this.writer = writer;
        this.enabled = enabled;
        this.requests = new ArrayBlockingQueue<>(queueSize);
        this.logins = new ArrayBlockingQueue<>(Math.max(100, queueSize / 10));
    }

    public void request(RequestLogEntry entry) {
        if (enabled && !requests.offer(entry)) {
            dropped(1);
        }
    }

    public void login(LoginLogEntry entry) {
        if (enabled && !logins.offer(entry)) {
            dropped(1);
        }
    }

    /** Wpisy, które przepadły od startu (pełna kolejka albo błąd zapisu). */
    public long dropped() {
        return dropped.get();
    }

    /** Zapisuje wszystko, co czeka (testy i zatrzymanie backendu). */
    public void flush() {
        while (!requests.isEmpty() || !logins.isEmpty()) {
            if (!writeBatch()) {
                return;
            }
        }
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!enabled) {
            return;
        }
        running = true;
        worker = Thread.ofVirtual().name("admin-logs").start(this::loop);
    }

    @Override
    public void destroy() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        flush();
    }

    private void loop() {
        while (running) {
            try {
                // Paczka co sekundę: przy ruchu sklepu to kilka-kilkadziesiąt wierszy na jeden INSERT.
                Thread.sleep(1_000);
                flush();
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                warn("Zapis logów panelu administratora nie powiódł się", e);
            }
        }
    }

    /** Jedna paczka; {@code false}, gdy zapis się nie udał (wpisy przepadają). */
    private boolean writeBatch() {
        flushLock.lock();
        try {
            List<RequestLogEntry> requestBatch = new ArrayList<>(BATCH);
            List<LoginLogEntry> loginBatch = new ArrayList<>();
            requests.drainTo(requestBatch, BATCH);
            logins.drainTo(loginBatch, BATCH);
            if (requestBatch.isEmpty() && loginBatch.isEmpty()) {
                return true;
            }
            try {
                writer.save(requestBatch, loginBatch);
                return true;
            } catch (RuntimeException e) {
                dropped(requestBatch.size() + loginBatch.size());
                warn("Zapis logów panelu administratora nie powiódł się, wpisy przepadły", e);
                return false;
            }
        } finally {
            flushLock.unlock();
        }
    }

    private void dropped(int count) {
        dropped.addAndGet(count);
        warn("Kolejka logów panelu administratora jest pełna, wpisy przepadają", null);
    }

    private void warn(String message, RuntimeException error) {
        Instant now = Instant.now();
        if (lastWarning.plus(WARN_EVERY).isAfter(now)) {
            return;
        }
        lastWarning = now;
        log.warn("{} (przepadło od startu: {})", message, dropped.get(), error);
    }
}
