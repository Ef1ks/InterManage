package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.intermanage.backend.admin.component.RequestDescriptions;
import com.intermanage.backend.admin.entity.RequestOrigin;

/**
 * Każdy endpoint API ma opis na stronie Żądania w panelu administratora (plik admin/request-descriptions.txt),
 * a w pliku nie ma opisów ścieżek, których już nie ma.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RequestDescriptionsIntegrationTests {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Autowired
    RequestDescriptions descriptions;

    @Test
    void everyEndpointHasDescriptionAndNoneIsStale() {
        List<String> missing = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<String> patterns = info.getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : patterns) {
                if (!pattern.startsWith("/api/")) {
                    continue;
                }
                if (methods.isEmpty()) {
                    missing.add("bez metody HTTP: " + pattern);
                }
                for (RequestMethod method : methods) {
                    RequestDescriptions.Entry entry = descriptions.find(method.name(), pattern, null);
                    if (entry == null) {
                        missing.add(method + " " + pattern);
                    } else {
                        used.add(entry.method() + " " + entry.route());
                    }
                }
            }
        }
        List<String> stale = descriptions.entries().stream()
                .map(entry -> entry.method() + " " + entry.route())
                .filter(key -> !used.contains(key))
                .sorted()
                .toList();

        assertThat(missing).as("Endpointy bez opisu w admin/request-descriptions.txt").isEmpty();
        assertThat(stale).as("Opisy ścieżek, których nie ma w kontrolerach").isEmpty();
    }

    @Test
    void pathsWithoutPatternAreDescribedByTheMostSpecificEntry() {
        String store = "/api/stores/0192f0c8-0000-7000-8000-000000000001";
        RequestDescriptions.Entry count = descriptions.find("GET", null, store + "/collector-files/count");
        assertThat(count.action()).isEqualTo("Licznik plików w menu");
        assertThat(count.origin()).isEqualTo(RequestOrigin.AUTO);
        assertThat(descriptions.find("GET", null, store + "/collector-files/0192f0c8-0000-7000-8000-000000000002")
                .action()).isEqualTo("Plik z kolektora");
        assertThat(descriptions.find("GET", null, "/api/nie-ma-takiej")).isNull();
        // Endpoint bez stałego źródła: decyduje nagłówek przeglądarki.
        RequestDescriptions.Entry invoices = descriptions.find("GET", null, store + "/ksef/invoices");
        assertThat(descriptions.origin(invoices, "user")).isEqualTo(RequestOrigin.USER);
        assertThat(descriptions.origin(invoices, null)).isNull();
        assertThat(descriptions.origin(count, "user")).isEqualTo(RequestOrigin.AUTO);
    }
}
