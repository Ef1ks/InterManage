package com.intermanage.backend;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Baza dla testów integracyjnych: jeden kontener PostgreSQL na cały przebieg testów. Migracje Flyway idą raz, do bazy-wzorca,
 * a każdy kontekst Springa (różne properties, mocki) dostaje własną kopię przez {@code CREATE DATABASE … TEMPLATE},
 * więc konteksty nie widzą swoich danych. Wcześniej każdy z ~24 kontekstów stawiał własny kontener i migrował go od zera.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    DynamicPropertyRegistrar testDatabase() {
        String url = SharedPostgres.newDatabase();
        return registry -> {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", SharedPostgres.CONTAINER::getUsername);
            registry.add("spring.datasource.password", SharedPostgres.CONTAINER::getPassword);
            // Konteksty zostają w pamięci podręcznej Springa przez cały przebieg, każdy z własną pulą połączeń do tego
            // samego serwera: bez stałych 10 bezczynnych połączeń na kontekst.
            registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        };
    }

    static final class SharedPostgres {

        // Pule wszystkich kontekstów łączą się z jednym serwerem. fsync i synchronous_commit wyłączone: dane testów
        // nie muszą przetrwać awarii, a zapis jest szybszy.
        static final PostgreSQLContainer CONTAINER = start();

        private static final String TEMPLATE = "intermanage_template";
        private static final AtomicInteger COUNTER = new AtomicInteger();
        private static boolean templateReady;

        private SharedPostgres() {
        }

        private static PostgreSQLContainer start() {
            PostgreSQLContainer container = new PostgreSQLContainer("postgres:17")
                .withCommand("postgres", "-c", "max_connections=500", "-c", "fsync=off", "-c",
                    "synchronous_commit=off", "-c", "full_page_writes=off");
            container.start();
            return container;
        }

        static synchronized String newDatabase() {
            if (!templateReady) {
                execute("CREATE DATABASE " + TEMPLATE);
                Flyway.configure().dataSource(url(TEMPLATE), CONTAINER.getUsername(), CONTAINER.getPassword())
                    .load().migrate();
                // Kopia wymaga, żeby nikt nie był połączony ze wzorcem.
                execute("ALTER DATABASE " + TEMPLATE + " WITH ALLOW_CONNECTIONS false");
                templateReady = true;
            }
            String name = "test_" + COUNTER.incrementAndGet();
            execute("CREATE DATABASE " + name + " TEMPLATE " + TEMPLATE);
            return url(name);
        }

        private static String url(String database) {
            return "jdbc:postgresql://" + CONTAINER.getHost() + ":"
                + CONTAINER.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + database;
        }

        private static void execute(String sql) {
            try (Connection connection = DriverManager.getConnection(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(),
                CONTAINER.getPassword()); Statement statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException e) {
                throw new IllegalStateException("Nie udało się przygotować bazy testów: " + sql, e);
            }
        }
    }
}
