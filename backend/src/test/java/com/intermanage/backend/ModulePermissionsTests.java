package com.intermanage.backend;

import static com.intermanage.backend.auth.entity.PermissionCategory.*;
import static com.intermanage.backend.auth.entity.PermissionLevel.EDIT;
import static com.intermanage.backend.auth.entity.PermissionLevel.VIEW;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.component.StoreRoleDefaults;
import com.intermanage.backend.auth.entity.LegacyPermissions;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;

/** Podział uprawnień na moduły: każdy adres ma moduł, każdy moduł coś chroni, a przejście nikomu nie zmienia dostępu. */
class ModulePermissionsTests {

    private static final Pattern AUTHORITY = Pattern.compile("'([A-Z_]+):(VIEW|EDIT)'");
    /** Uprawnienie raportu wskazanego w adresie ({@code #report.module()}). */
    private static final String REPORT_FROM_PATH = "#report.module()";
    /** Sprawdzane w serwisie, bo pisać na czacie może każdy. */
    private static final Set<PermissionCategory> CHECKED_IN_SERVICE = Set.of(CHAT);

    @Test
    void everyStoreEndpointIsProtectedByAKnownModule() {
        List<String> problems = new ArrayList<>();
        for (Endpoint endpoint : endpoints()) {
            if (endpoint.path().startsWith("/api/stores/{storeId}") && endpoint.rule() == null) {
                problems.add(endpoint.name() + ": brak @PreAuthorize");
            }
            for (String[] used : authorities(endpoint.rule())) {
                PermissionCategory category = PermissionCategory.valueOf(used[0]);
                if (used[1].equals("EDIT") && !category.manageable()) {
                    problems.add(endpoint.name() + ": " + category + " nie ma Zarządzania");
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void everyModuleProtectsSomethingAndManagementChangesSomething() {
        Set<String> used = new HashSet<>();
        for (Endpoint endpoint : endpoints()) {
            authorities(endpoint.rule()).forEach(authority -> used.add(authority[0] + ":" + authority[1]));
        }
        for (PermissionCategory module : PermissionCategory.modules()) {
            if (CHECKED_IN_SERVICE.contains(module)) {
                continue;
            }
            assertThat(used).as(module.label()).containsAnyOf(module + ":VIEW", module + ":EDIT");
            if (module.manageable() && module != REPORT_SHELF_PRICES) {
                assertThat(used).as("Zarządzanie: " + module.label()).contains(module + ":EDIT");
            }
        }
        assertThat(endpoints()).anyMatch(endpoint -> endpoint.rule() != null
                && endpoint.rule().contains(REPORT_FROM_PATH) && endpoint.rule().contains(":EDIT"));
    }

    @Test
    void migrationMovesPermissionsLikeTheCode() throws IOException {
        String sql = new ClassPathResource("db/migration/V349__module_permissions.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        Matcher row = Pattern.compile("\\('([A-Z_]+)', '([A-Z_]+)', (true|false), (true|false)\\)").matcher(sql);
        List<LegacyPermissions.Origin> moved = new ArrayList<>();
        while (row.find()) {
            PermissionCategory module = PermissionCategory.valueOf(row.group(1));
            assertThat(Boolean.parseBoolean(row.group(3))).as(module.name()).isEqualTo(module.manageable());
            moved.add(new LegacyPermissions.Origin(module, PermissionCategory.valueOf(row.group(2)),
                    Boolean.parseBoolean(row.group(4))));
        }
        assertThat(moved).containsExactlyInAnyOrderElementsOf(LegacyPermissions.ORIGINS);
    }

    /** Domyślne rangi sprzed podziału, przeliczone jak w migracji, mają to samo co domyślne rangi nowego sklepu. */
    @Test
    void defaultRanksKeepTheirAccess() {
        Map<PermissionCategory, PermissionLevel> director = legacyAll();
        Map<PermissionCategory, PermissionLevel> manager = legacyAll();
        manager.put(STAFF, VIEW);
        manager.remove(STAFF_RECORDS);
        manager.put(STORE_LOG, VIEW);
        assertRank("DIRECTOR", director);
        assertRank("MANAGER", manager);
        assertRank("DEPUTY_MANAGER", manager);
        assertRank("EMPLOYEE", Map.of(SALES, VIEW, INVENTORY, VIEW, SHELF_MAP, VIEW));
        assertRank("IT", Map.of(IMPORTS, EDIT, DATA_ENTRY, EDIT, KSEF_INVOICES, EDIT, INVENTORY, VIEW, STORE_LOG, VIEW));
        assertRank("HR", Map.of(STAFF, EDIT, STAFF_RECORDS, EDIT, STAFF_SCHEDULE, VIEW, STAFF_TIME, EDIT));
    }

    @Test
    void sharedPermissionsFollowFromModules() {
        Map<PermissionCategory, PermissionLevel> granted = PermissionCategory.withDerived(
                Map.of(REPORT_ZERO_STOCK, VIEW, REPORT_LOYALTY, EDIT, BAKERY_CHECK, VIEW));
        assertThat(granted).containsEntry(SALES, EDIT).containsEntry(DATA_TOOLS, VIEW).doesNotContainKey(DATA_ENTRY);
        assertThat(PermissionCategory.withDerived(Map.of(ARTICLE_CHANGES, VIEW))).containsEntry(DATA_TOOLS, EDIT);
        assertThat(PermissionCategory.withDerived(Map.of(LEAFLET_LABELS, VIEW))).doesNotContainKey(DATA_TOOLS);
        assertThat(PermissionCategory.withDerived(Map.of(INVENTORY, EDIT))).hasSize(1);
    }

    private static void assertRank(String key, Map<PermissionCategory, PermissionLevel> legacy) {
        StoreRoleDefaults.Definition definition = StoreRoleDefaults.ALL.stream()
                .filter(one -> one.key().equals(key)).findFirst().orElseThrow();
        assertThat(definition.permissions()).as(key).isEqualTo(LegacyPermissions.expand(legacy));
    }

    /** Dawne „edycja wszystkiego” Dyrektora: 30 kategorii bez Wyników sklepów i Agenta. */
    private static Map<PermissionCategory, PermissionLevel> legacyAll() {
        Map<PermissionCategory, PermissionLevel> result = new EnumMap<>(PermissionCategory.class);
        for (PermissionCategory category : List.of(SALES, INVENTORY, ORDERS, STAFF, IMPORTS, DELI_ORDERS, DOCUMENTS,
                DELI_PRICES, KSEF_INVOICES, DATA_ENTRY, SUPPLIERS, MEAT_PURCHASES, DELI_PRODUCTION, STAFF_RECORDS,
                STAFF_SCHEDULE, STAFF_TIME, DASHBOARD, CASH_REPORT, STORE_LOG, CHAT, SHELF_MAP, BUTCHER_PRODUCTION,
                ACCOUNTS, DELIVERY_INTAKE, TRANSFERS, SUPPLIER_OFFERS, ASSISTANT)) {
            result.put(category, EDIT);
        }
        return result;
    }

    private record Endpoint(String name, String path, String rule) {
    }

    private static List<String[]> authorities(String rule) {
        List<String[]> result = new ArrayList<>();
        Matcher matcher = AUTHORITY.matcher(rule == null ? "" : rule);
        while (matcher.find()) {
            result.add(new String[] { matcher.group(1), matcher.group(2) });
        }
        return result;
    }

    private static List<Endpoint> endpoints() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Endpoint> result = new ArrayList<>();
        scanner.findCandidateComponents("com.intermanage.backend").forEach(bean -> {
            Class<?> type;
            try {
                type = Class.forName(bean.getBeanClassName());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            String prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
            PreAuthorize typeRule = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
            for (Method method : type.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                PreAuthorize own = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                PreAuthorize rule = own == null ? typeRule : own;
                result.add(new Endpoint(type.getSimpleName() + "." + method.getName(),
                        prefix + (mapping.path().length == 0 ? "" : mapping.path()[0]),
                        rule == null ? null : rule.value()));
            }
        });
        return result;
    }
}
