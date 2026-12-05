package com.intermanage.backend.admin.component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;

import com.intermanage.backend.admin.dto.LogTailResponse.Entry;

/**
 * Ostatnie wpisy logu backendu w pamięci (od INFO, wszystkie loggery) dla panelu administratora: panel dopytuje co
 * kilka sekund o wpisy nowsze niż ostatni, który ma. Bez zapisu do bazy: po restarcie ogon zaczyna się od nowa, a
 * ostrzeżenia i błędy aplikacji zostają w dzienniku sklepu ({@code StoreEventLogAppender}).
 */
@Component
public class BackendLogTail implements SmartInitializingSingleton, DisposableBean {

    private static final int MESSAGE_LENGTH = 4_000;
    private static final int STACK_LENGTH = 12_000;

    private final int capacity;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final Instant startedAt = Instant.now();
    private long nextId = 1;
    private TailAppender appender;

    public BackendLogTail(@Value("${app.admin.logs.tail-size:3000}") int capacity) {
        this.capacity = capacity;
    }

    /** Wpisy nowsze niż {@code afterId} (najstarsze pierwsze), najwyżej {@code limit} ostatnich. */
    public synchronized List<Entry> after(long afterId, int limit) {
        List<Entry> newer = new ArrayList<>();
        var iterator = entries.descendingIterator();
        while (iterator.hasNext() && newer.size() < limit) {
            Entry entry = iterator.next();
            if (entry.id() <= afterId) {
                break;
            }
            newer.add(entry);
        }
        return newer.reversed();
    }

    /**
     * Id, które dostanie następny wpis. Panel po restarcie backendu ma większe id niż ogon, więc gdy {@code afterId}
     * jest większe, zaczyna od nowa.
     */
    public synchronized long nextId() {
        return nextId;
    }

    /** Ile wpisów danego poziomu przyszło od {@code since} (wykrywanie serii błędów). */
    public synchronized int count(String level, Instant since) {
        int count = 0;
        var iterator = entries.descendingIterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next();
            if (entry.at().isBefore(since)) {
                break;
            }
            if (level.equals(entry.level())) {
                count++;
            }
        }
        return count;
    }

    public Instant startedAt() {
        return startedAt;
    }

    synchronized void add(ILoggingEvent event) {
        Map<String, String> mdc = event.getMDCPropertyMap();
        IThrowableProxy throwable = event.getThrowableProxy();
        entries.addLast(new Entry(nextId++, Instant.ofEpochMilli(event.getTimeStamp()), event.getLevel().toString(),
                event.getLoggerName(), event.getThreadName(), cut(event.getFormattedMessage(), MESSAGE_LENGTH),
                throwable == null ? null : cut(ThrowableProxyUtil.asString(throwable), STACK_LENGTH),
                mdc.get("storeId"), mdc.get("userId")));
        while (entries.size() > capacity) {
            entries.removeFirst();
        }
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
            return;
        }
        appender = new TailAppender(this);
        appender.setContext(context);
        appender.start();
        context.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(appender);
    }

    @Override
    public void destroy() {
        if (appender != null && LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(appender);
            appender.stop();
        }
    }

    private static String cut(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length - 1) + "…";
    }

    private static final class TailAppender extends AppenderBase<ILoggingEvent> {

        private final BackendLogTail tail;

        TailAppender(BackendLogTail tail) {
            this.tail = tail;
            setName("ADMIN_LOG_TAIL");
        }

        @Override
        protected void append(ILoggingEvent event) {
            if (event.getLevel().isGreaterOrEqual(Level.INFO)) {
                tail.add(event);
            }
        }
    }
}
