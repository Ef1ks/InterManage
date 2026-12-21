package com.intermanage.backend.produceorder.backtest;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.intermanage.backend.produceorder.service.ProduceOrderService;

/** Tymczasowe, nie do commita: propozycje na kopii danych, obok prawdziwej sprzedaży. */
@EnabledIfSystemProperty(named = "backtest.out", matches = ".+")
@SpringBootTest(classes = BacktestDump.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5434/produce_check",
        "spring.datasource.username=postgres", "spring.datasource.password=check",
        "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
class BacktestDump {

    static final class ScheduleCalendarCheck {
        static boolean open(LocalDate day) {
            return !com.intermanage.backend.staff.component.ScheduleCalendar.isClosed(day);
        }
    }

    @Configuration
    @EntityScan("com.intermanage.backend")
    @EnableJpaRepositories("com.intermanage.backend")
    @EnableTransactionManagement
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            TransactionAutoConfiguration.class})
    @Import({ProduceOrderService.class, com.intermanage.backend.produceorder.mapper.ProduceCalendarMapperImpl.class})
    static class Config {
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.intermanage.backend.common.component.LiveEvents live;

    @Autowired
    ProduceOrderService service;

    @Test
    void dump() throws Exception {
        UUID store = UUID.fromString(System.getProperty("backtest.store"));
        LocalDate from = LocalDate.parse(System.getProperty("backtest.from"));
        LocalDate to = LocalDate.parse(System.getProperty("backtest.to"));
        String out = System.getProperty("backtest.out");
        try (PrintWriter items = new PrintWriter(Files.newBufferedWriter(Path.of(out + "_items.csv")));
                PrintWriter articles = new PrintWriter(Files.newBufferedWriter(Path.of(out + "_articles.csv")))) {
            items.println("delivery;kind;name;kg;basis;forecast;quantity;sold;used;promo;season;lossFactor;dailyNow;value;flags;days");
            articles.println("delivery;kind;kg;itm8;name;weighed;pack;quantity;share;lastSale;promotion");
            for (LocalDate delivery = from; !delivery.isAfter(to); delivery = delivery.plusDays(1)) {
                if (!ScheduleCalendarCheck.open(delivery)) {
                    continue;
                }
                if (delivery.getDayOfWeek() == DayOfWeek.SUNDAY && Integer.getInteger("backtest.span", 2) > 1) {
                    continue;
                }
                var proposal = service.proposal(store, delivery.minusDays(1), delivery, delivery.plusDays(Integer.getInteger("backtest.span", 2)));
                for (var item : proposal.items()) {
                    items.println(String.join(";", delivery.toString(), item.kindId().toString(), item.name(),
                            String.valueOf(item.kilograms()), item.basis().name(), s(item.forecast()), s(item.quantity()),
                            s(item.sold()), s(item.used()), s(item.promoFactor()), s(item.seasonFactor()),
                            s(item.lossFactor()), s(item.dailyNow()), s(item.value()), item.flags().toString(), item.days().stream().map(BacktestDump::s).collect(java.util.stream.Collectors.joining("|"))));
                    for (var article : item.articles()) {
                        articles.println(String.join(";", delivery.toString(), item.kindId().toString(),
                                String.valueOf(item.kilograms()), article.itm8(), article.name(),
                                String.valueOf(article.weighed()), s(article.packKilograms()), s(article.quantity()),
                                s(article.share()), String.valueOf(article.lastSale()),
                                String.valueOf(article.promotion())));
                    }
                }
            }
        }
    }

    private static String s(Object value) {
        return value == null ? "" : value instanceof java.math.BigDecimal number ? number.toPlainString()
                : value.toString();
    }
}
