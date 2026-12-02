package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.staff.component.ScheduleCalendar;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class StaffTimeIntegrationTests {

    private static final String DAY = "2026-12-01";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    com.intermanage.backend.staff.service.StaffTimeAnomalyService anomalies;

    @Autowired
    com.intermanage.backend.staff.service.StaffTimeService timeService;

    private Cookie owner;
    private String store;
    private String department;
    private String position;
    private String employee;

    @org.junit.jupiter.api.AfterEach
    void systemClock() {
        timeService.useClock(null);
    }

    @BeforeEach
    void setUp() throws Exception {
        // Brak liczy się tylko do bieżącej chwili, a dzień testowy bywa jeszcze przed nami: karty liczą jak po nim.
        java.time.Instant afterDay = java.time.LocalDate.parse(DAY).plusDays(1).atStartOfDay(StoreTime.ZONE)
                .toInstant();
        java.time.Instant now = java.time.Instant.now();
        timeService.useClock(java.time.Clock.fixed(now.isAfter(afterDay) ? now : afterDay, StoreTime.ZONE));
        owner = login("wlasciciel", "haslo-wlasciciela");
        store = createStore(randomNip());
        String role = createRole("{\"SALES\":\"VIEW\"}");
        String departments = send(owner, post(staff("/departments")), "{\"name\":\"Kasy\"}")
                .andReturn().getResponse().getContentAsString();
        department = JsonPath.read(departments, "$[0].id");
        String positions = send(owner, post(staff("/positions")), "{\"departmentId\":\"" + department
                + "\",\"name\":\"Kasjer\",\"roleId\":\"" + TestRanks.rank(jdbc, role, store) + "\",\"shifts\":[]}")
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(positions, "$[?(@.name=='Kasy')].positions[0].id");
        position = ids.getFirst();
        employee = invite();
        send(owner, post(staff("/records/" + employee + "/contracts")),
                "{\"kind\":\"EMPLOYMENT\",\"employmentType\":\"INDEFINITE\",\"startDate\":\"2026-01-01\","
                        + "\"fteNumerator\":1,\"fteDenominator\":1,\"fixedTermExempt\":false}")
                .andExpect(status().isOk());
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"" + DAY
                + "\",\"start\":\"06:00\",\"end\":\"14:00\",\"storeId\":null}]}")
                .andExpect(status().isOk());
    }

    @Test
    void timeOutsideScheduleWaitsForDecisionAndPrints() throws Exception {
        simulate("05:55");
        simulate("14:05");
        day().andExpect(status().isOk())
                .andExpect(jsonPath("$.rows", hasSize(1)))
                .andExpect(jsonPath("$.rows[0].days[0].worked").value(480))
                .andExpect(jsonPath("$.rows[0].days[0].pending").value(10))
                .andExpect(jsonPath("$.rows[0].days[0].punches", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].days[0].segments[0].part").value("OVERTIME"))
                .andExpect(jsonPath("$.rows[0].days[0].segments[0].status").value("PENDING"));

        String id = JsonPath.read(decide("OVERTIME", "05:55", "06:00", "EMPLOYER_ORDER")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        decide("OVERTIME", "14:00", "14:05", "REJECTED").andExpect(status().isOk());
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(485))
                .andExpect(jsonPath("$.rows[0].days[0].overtime").value(5))
                .andExpect(jsonPath("$.rows[0].days[0].pending").value(0))
                .andExpect(jsonPath("$.rows[0].totals.worked").value(485));

        // Bez danych pracodawcy (a w testach bez klucza GUS) wniosek nie dostaje nazwy sklepu z aplikacji.
        send(owner, get(staff("/time/settings")), null)
                .andExpect(jsonPath("$.employer.saved").value(false))
                .andExpect(jsonPath("$.employer.fromGus").value(false))
                .andExpect(jsonPath("$.employer.name").isEmpty());
        send(owner, get(staff("/time/decisions/" + id + "/pdf")), null).andExpect(status().isConflict());
        send(owner, put(staff("/time/settings/employer")),
                "{\"name\":\"TRYTOMA Sp. z o.o.\",\"address\":\"ul. Polna 1, 65-001 Zielona Góra\"}")
                .andExpect(jsonPath("$.employer.saved").value(true))
                .andExpect(jsonPath("$.employer.name").value("TRYTOMA Sp. z o.o."));
        send(owner, get(staff("/time/decisions/" + id + "/pdf")), null)
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

        // Cofnięcie decyzji to znacznik: odcinek znów czeka, a przywrócenie go przyjmuje.
        send(owner, delete(staff("/time/decisions/" + id)), null).andExpect(status().isNoContent());
        day().andExpect(jsonPath("$.rows[0].days[0].pending").value(5));
        send(owner, post(staff("/time/decisions/" + id + "/restore")), null).andExpect(status().isNoContent());
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(485));

        // Odcinka, którego nie ma w karcie, nie da się rozstrzygnąć.
        decide("OVERTIME", "15:00", "16:00", "EMPLOYER_ORDER").andExpect(status().isConflict());
    }

    @Test
    void presenceComparesPunchedWithScheduleNow() throws Exception {
        LocalDateTime start = LocalDateTime.now(StoreTime.ZONE).minusHours(1).truncatedTo(ChronoUnit.MINUTES);
        Assumptions.assumeTrue(ScheduleCalendar.holiday(start.toLocalDate()) == null, "w zamknięte święto nie ma zmian");
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department + "\",\"month\":\""
                + YearMonth.from(start) + "\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\""
                + start.toLocalDate() + "\",\"start\":\"" + start.toLocalTime() + "\",\"end\":\""
                + start.toLocalTime().plusHours(3) + "\",\"storeId\":null}]}")
                .andExpect(status().isOk());

        // Zmiana trwa, a wejścia nie ma: osoba czeka na liście „nie odbili się”.
        send(owner, get(staff("/time/presence")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.present").value(0))
                .andExpect(jsonPath("$.scheduledNow").value(1))
                .andExpect(jsonPath("$.missing", hasSize(1)))
                .andExpect(jsonPath("$.missing[0].employeeId").value(employee));

        send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\""
                + start.plusMinutes(5) + ":00\"}").andExpect(status().isNoContent());
        send(owner, get(staff("/time/presence")), null)
                .andExpect(jsonPath("$.present").value(1))
                .andExpect(jsonPath("$.scheduledNow").value(1))
                .andExpect(jsonPath("$.missing", hasSize(0)))
                .andExpect(jsonPath("$.unscheduled", hasSize(0)));
    }

    @Test
    void signedRequestIsAttachedReplacedAndRestored() throws Exception {
        simulate("05:50");
        simulate("14:10");
        String request = JsonPath.read(decide("OVERTIME", "05:50", "06:00", "EMPLOYEE_REQUEST")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        String rejected = JsonPath.read(decide("OVERTIME", "14:00", "14:10", "REJECTED")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        byte[] pdf = "%PDF-1.4 podpisany wniosek".getBytes();

        // Plik dołącza się tylko do polecenia albo wniosku; nie-PDF i nie-zdjęcie jest odrzucany.
        attach(rejected, "wniosek.pdf", pdf).andExpect(status().isBadRequest());
        attach(request, "wniosek.txt", "zwykly tekst".getBytes()).andExpect(status().isBadRequest());

        String first = JsonPath.read(attach(request, "wniosek.pdf", pdf).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        day().andExpect(jsonPath("$.rows[0].days[0].segments[0].signedFile.id").value(first))
                .andExpect(jsonPath("$.rows[0].days[0].segments[0].signedFile.fileName").value("wniosek.pdf"))
                .andExpect(jsonPath("$.rows[0].days[0].segments[2].signedFile").doesNotExist());
        send(owner, get(staff("/time/decisions/" + request + "/file")), null)
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(pdf));

        // Wymiana zostawia poprzedni plik ze znacznikiem.
        attach(request, "skan.pdf", pdf).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select count(*) from staff_time_decision_files where decision_id = ?::uuid and removed_at is not null""",
                Long.class, request)).isOne();

        send(owner, delete(staff("/time/decisions/" + request + "/file")), null).andExpect(status().isNoContent());
        send(owner, get(staff("/time/decisions/" + request + "/file")), null).andExpect(status().isNotFound());
        send(owner, post(staff("/time/decisions/" + request + "/file/" + first + "/restore")), null)
                .andExpect(status().isNoContent());
        day().andExpect(jsonPath("$.rows[0].days[0].segments[0].signedFile.id").value(first));
    }

    @Test
    void mandateGetsHourRecordFromPunchesAndOthersAreListedWithReason() throws Exception {
        String mandate = invite();
        send(owner, post(staff("/records/" + mandate + "/contracts")),
                "{\"kind\":\"MANDATE\",\"startDate\":\"2026-01-01\",\"fteNumerator\":1,\"fteDenominator\":1,"
                        + "\"fixedTermExempt\":false}")
                .andExpect(status().isOk());
        invite();
        // Zlecenie: ewidencja godzin z samych odbić (art. 8a ustawy o minimalnym wynagrodzeniu), bez grafiku nie ma
        // czasu czekającego na decyzję.
        for (String time : List.of("08:00", "12:30")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + mandate + "\",\"at\":\"" + DAY + "T"
                    + time + ":00\"}").andExpect(status().isNoContent());
        }
        day().andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.rows[?(@.civil == true)].employeeId").value(mandate))
                .andExpect(jsonPath("$.rows[?(@.civil == true)].days[0].worked").value(270))
                .andExpect(jsonPath("$.rows[?(@.civil == true)].days[0].pending").value(0))
                .andExpect(jsonPath("$.withoutCard", hasSize(1)))
                .andExpect(jsonPath("$.withoutCard[0].reason").value("brak umowy w Kadrach"));
    }

    private ResultActions attach(String decisionId, String name, byte[] bytes) throws Exception {
        return mvc.perform(multipart(HttpMethod.PUT, staff("/time/decisions/" + decisionId + "/file"))
                .file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
                .cookie(owner).with(csrf()));
    }

    @Test
    void lateArrivalCanBeJustifiedAndToleranceSkipsSmallDifferences() throws Exception {
        simulate("06:10");
        simulate("13:57");
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(467))
                .andExpect(jsonPath("$.rows[0].days[0].shortfall").value(13));
        decide("SHORTFALL", "06:00", "06:10", "JUSTIFIED").andExpect(status().isOk());
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(477));

        send(owner, put(staff("/schedule/settings/" + department)),
                "{\"managerIds\":[],\"minimums\":[],\"toleranceMinutes\":5}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toleranceMinutes").value(5));
        day().andExpect(jsonPath("$.toleranceMinutes").value(5))
                .andExpect(jsonPath("$.rows[0].days[0].worked").value(480))
                .andExpect(jsonPath("$.rows[0].days[0].shortfall").value(0));
    }

    /** Zaokrąglanie sklepu: wejście w górę, wyjście w dół; surowe odbicia zostają takie, jak były. */
    @Test
    void storeRulesRoundPunchesInEmployersDirection() throws Exception {
        simulate("06:10");
        simulate("13:57");
        send(owner, get(staff("/time/settings/rules")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.saved").value(false))
                .andExpect(jsonPath("$.roundingMinutes").value(0))
                .andExpect(jsonPath("$.punchCooldownSeconds").value(10))
                .andExpect(jsonPath("$.finalApprover").value("MANAGER"));
        rules(7, 10, "MANAGER").andExpect(status().isBadRequest());
        rules(15, 5, "MANAGER").andExpect(status().isBadRequest());
        rules(15, 10, "HR").andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true))
                .andExpect(jsonPath("$.finalApprover").value("HR"));

        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(450))
                .andExpect(jsonPath("$.rows[0].days[0].shortfall").value(30))
                .andExpect(jsonPath("$.rows[0].days[0].punches[0].at").value(DAY + "T06:10:00"))
                .andExpect(jsonPath("$.rows[0].days[0].punches[1].at").value(DAY + "T13:57:00"));
        Integer active = jdbc.queryForObject("select count(*) from staff_time_store_rules where store_id = ?::uuid "
                + "and deleted_at is null", Integer.class, store);
        assertThat(active).isOne();
    }

    /** Ta sama karta w czasie blokady sklepu nie daje nowego odbicia: odpowiedź opisuje wcześniejsze. */
    @Test
    void cardTouchedAgainWithinCooldownIsNotSecondPunch() throws Exception {
        String settings = send(owner, post(staff("/time/settings/readers")), "{\"name\":\"Wejście\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(settings, "$.readers[0].token");
        send(owner, put(staff("/time/settings/cards/" + employee)), "{\"cardUid\":\"0CD1\"}")
                .andExpect(status().isOk());
        rules(0, 30, "MANAGER").andExpect(status().isOk());

        String entry = reader(token, "0CD1", "2026-12-01T04:58:00Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.repeated").value(false)).andReturn().getResponse().getContentAsString();
        reader(token, "0CD1", "2026-12-01T04:58:20Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.repeated").value(true))
                .andExpect(jsonPath("$.direction").value("IN"))
                .andExpect(jsonPath("$.punchId").value((String) JsonPath.read(entry, "$.punchId")));
        reader(token, "0CD1", "2026-12-01T04:58:40Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.repeated").value(false))
                .andExpect(jsonPath("$.direction").value("OUT"));
        reader(token, "0CD1", "2026-12-01T04:58:50Z").andExpect(jsonPath("$.repeated").value(true))
                .andExpect(jsonPath("$.direction").value("OUT"));
        Integer saved = jdbc.queryForObject("select count(*) from staff_time_punches where employee_id = ?::uuid",
                Integer.class, employee);
        assertThat(saved).isEqualTo(2);
    }

    /** Sklep proponuje swoje zasady sklepowi zaprzyjaźnionemu, a ten je przyjmuje albo odrzuca. */
    @Test
    void rulesAreOfferedToPartnerStoreAndAccepted() throws Exception {
        String other = createStore(randomNip());
        rules(10, 20, "HR").andExpect(status().isOk());
        send(owner, post(staff("/time/settings/rules/offers")), "{\"storeIds\":[\"" + other + "\"]}")
                .andExpect(status().isBadRequest());

        String invitation = send(owner, post("/api/stores/" + store + "/partners"), "{\"storeId\":\"" + other + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String partnerId = JsonPath.read(invitation, "$.partners[0].id");
        send(owner, post("/api/stores/" + other + "/partners/" + partnerId + "/accept"), null)
                .andExpect(status().isOk());

        send(owner, post(staff("/time/settings/rules/offers")), "{\"storeIds\":[\"" + other + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.outgoing[0].storeId").value(other));
        String incoming = send(owner, get("/api/stores/" + other + "/staff/time/settings/rules"), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.incoming[0].roundingMinutes").value(10))
                .andExpect(jsonPath("$.roundingMinutes").value(0))
                .andReturn().getResponse().getContentAsString();
        String offerId = JsonPath.read(incoming, "$.incoming[0].id");
        send(owner, post(staff("/time/settings/rules/offers/" + offerId + "/accept")), null)
                .andExpect(status().isForbidden());
        send(owner, post("/api/stores/" + other + "/staff/time/settings/rules/offers/" + offerId + "/accept"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundingMinutes").value(10))
                .andExpect(jsonPath("$.punchCooldownSeconds").value(20))
                .andExpect(jsonPath("$.finalApprover").value("HR"))
                .andExpect(jsonPath("$.incoming").isEmpty());
        send(owner, post("/api/stores/" + other + "/staff/time/settings/rules/offers/" + offerId + "/reject"), null)
                .andExpect(status().isNotFound());
    }

    /**
     * Wniosek pracownika: składa go na odcinek ze swojej karty, kierownik działu akceptuje, a przy zatwierdzaniu przez
     * kadry dopiero kadry wpisują go do czasu pracy. Cofnięcie zdejmuje decyzję z karty.
     */
    @Test
    void employeeRequestGoesThroughManagerAndHr() throws Exception {
        simulate("06:10");
        simulate("13:57");
        Cookie worker = loginEmployee();
        String segment = ",\"start\":\"" + DAY + "T06:00:00\",\"end\":\"" + DAY + "T06:10:00\"";
        send(worker, post("/api/me/time-requests"), "{\"kind\":\"LATE_OR_EARLY\"" + segment + "}")
                .andExpect(status().isBadRequest());
        send(worker, post("/api/me/time-requests"), "{\"kind\":\"OVERTIME\"" + segment + ",\"reason\":\"x\"}")
                .andExpect(status().isConflict());
        String created = send(worker, post("/api/me/time-requests"),
                "{\"kind\":\"LATE_OR_EARLY\"" + segment + ",\"reason\":\"Korek po wypadku\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.byEmployee").value(true))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        send(worker, post("/api/me/time-requests"), "{\"kind\":\"LATE_OR_EARLY\"" + segment + ",\"reason\":\"x\"}")
                .andExpect(status().isConflict());
        send(worker, post(staff("/time/requests/" + id + "/approve")), null).andExpect(status().isForbidden());

        rules(0, 10, "HR").andExpect(status().isOk());
        String managerRole = createRole("{\"STAFF_TIME\":\"EDIT\"}");
        String managerId = user(managerRole);
        jdbc.update("insert into staff_department_managers (id, department_id, user_id, created_at)"
                + " values (gen_random_uuid(), ?::uuid, ?::uuid, now())", department, managerId);
        Cookie manager = loginUser(managerId);
        send(manager, get(staff("/time/requests/count")), null).andExpect(jsonPath("$.manager").value(1))
                .andExpect(jsonPath("$.hr").value(0));
        send(manager, post(staff("/time/requests/" + id + "/approve")), "{\"note\":\"OK\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("MANAGER_APPROVED"))
                .andExpect(jsonPath("$.canApprove").value(false));
        day().andExpect(jsonPath("$.rows[0].days[0].shortfall").value(13));

        String hrRole = createRole("{\"STAFF_RECORDS\":\"EDIT\"}");
        Cookie hr = loginUser(user(hrRole));
        send(hr, get(staff("/time/requests/count")), null).andExpect(jsonPath("$.hr").value(1));
        send(hr, post(staff("/time/requests/" + id + "/approve")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.hr.by").exists());
        day().andExpect(jsonPath("$.rows[0].days[0].shortfall").value(3))
                .andExpect(jsonPath("$.rows[0].days[0].segments[?(@.status=='JUSTIFIED_UNPAID')]").exists());
        mvc.perform(get(staff("/time/requests/pdf?ids=" + id)).cookie(owner)).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

        send(hr, post(staff("/time/requests/" + id + "/undo")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MANAGER_APPROVED"));
        day().andExpect(jsonPath("$.rows[0].days[0].shortfall").value(13));
        send(hr, post(staff("/time/requests/" + id + "/reject")), "{\"note\":\"Bez dokumentu\"}")
                .andExpect(jsonPath("$.status").value("REJECTED"));
        send(worker, get("/api/me/time-requests"), null).andExpect(jsonPath("$[0].status").value("REJECTED"))
                .andExpect(jsonPath("$[0].hr.note").value("Bez dokumentu"))
                .andExpect(jsonPath("$[0].history", hasSize(5)));
    }

    /** Zgłoszenie L4 zatwierdzają kadry i trafia do Kadr jako zwolnienie; pracownik może wycofać otwarte. */
    @Test
    void sickLeaveReportBecomesLeaveInRecords() throws Exception {
        Cookie worker = loginEmployee();
        String first = send(worker, post("/api/me/time-requests"),
                "{\"kind\":\"SICK_LEAVE\",\"from\":\"" + DAY + "\",\"to\":\"2026-12-03\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.needsHr").value(true))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(first, "$.id");
        send(worker, post("/api/me/time-requests"), "{\"kind\":\"SICK_LEAVE\",\"from\":\"2026-12-02\",\"to\":\""
                + "2026-12-04\"}").andExpect(status().isConflict());

        send(owner, post(staff("/time/requests/" + id + "/approve")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(jdbc.queryForObject("select count(*) from staff_leaves where employee_id = ?::uuid and kind = "
                + "'SICK' and deleted_at is null", Integer.class, employee)).isOne();
        send(owner, post(staff("/time/requests/" + id + "/undo")), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(jdbc.queryForObject("select count(*) from staff_leaves where employee_id = ?::uuid and kind = "
                + "'SICK' and deleted_at is null", Integer.class, employee)).isZero();

        send(worker, post("/api/me/time-requests/" + id + "/cancel"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        send(owner, post(staff("/time/requests/" + id + "/approve")), null).andExpect(status().isConflict());
    }

    /**
     * Aplikacja pracownika: różnice z ostatnich dni (spóźnienie i dłuższe zostanie wczoraj), wniosek na jedną z nich
     * zdejmuje ją z liczby do wyjaśnienia, a powiadomienie o nowych różnicach przychodzi raz.
     */
    @Test
    void employeeSeesAnomaliesAndIsNotifiedOnce() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw"));
        java.time.LocalDate open = today.minusDays(1);
        while (ScheduleCalendar.holiday(open) != null || open.toString().equals(DAY)) {
            open = open.minusDays(1);
        }
        // Zmiana z setUp w dniu testowym (DAY) od 1.12.2026 leży w ostatnich 14 dniach: odbita co do minuty nie jest
        // różnicą, więc liczą się tylko różnice z „wczoraj”.
        simulate("06:00");
        simulate("14:00");
        String day = open.toString();
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department + "\",\"month\":\""
                + day.substring(0, 7) + "\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"" + day
                + "\",\"start\":\"06:00\",\"end\":\"14:00\",\"storeId\":null}]}").andExpect(status().isOk());
        for (String time : List.of("07:00", "15:00")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\"" + day + "T"
                    + time + ":00\"}").andExpect(status().isNoContent());
        }
        Cookie worker = loginEmployee();
        send(worker, get("/api/me/time-anomalies"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.employee").value(true))
                .andExpect(jsonPath("$.open").value(2))
                .andExpect(jsonPath("$.items[?(@.part=='SHORTFALL')].kinds[0]").value("LATE_OR_EARLY"))
                .andExpect(jsonPath("$.items[?(@.part=='OVERTIME')].minutes").value(60));
        send(worker, post("/api/me/time-requests"), "{\"kind\":\"LATE_OR_EARLY\",\"start\":\"" + day
                + "T06:00:00\",\"end\":\"" + day + "T07:00:00\",\"reason\":\"Lekarz\"}")
                .andExpect(status().isCreated());
        send(worker, get("/api/me/time-anomalies"), null).andExpect(jsonPath("$.open").value(1))
                .andExpect(jsonPath("$.items[?(@.part=='SHORTFALL')].request.status").value("PENDING"));

        send(worker, put("/api/me/push-token"), "{\"token\":\"ExponentPushToken[test-" + employee
                + "]\",\"platform\":\"android\"}").andExpect(status().isNoContent());
        send(worker, put("/api/me/push-token"), "{\"token\":\"x\",\"platform\":\"web\"}")
                .andExpect(status().isBadRequest());
        if (open.equals(today.minusDays(1))) {
            assertThat(anomalies.notifyNew()).isPositive();
            assertThat(jdbc.queryForObject("select count(*) from staff_time_anomaly_notices where employee_id = "
                    + "?::uuid", Integer.class, employee)).isEqualTo(1);
        }
        anomalies.notifyNew();
        assertThat(jdbc.queryForObject("select count(*) from staff_time_anomaly_notices where employee_id = ?::uuid",
                Integer.class, employee)).isLessThanOrEqualTo(1);
        send(worker, post("/api/me/push-token/remove"), "{\"token\":\"ExponentPushToken[test-" + employee + "]\"}")
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from user_push_tokens where token = ? and deleted_at is null",
                Integer.class, "ExponentPushToken[test-" + employee + "]")).isZero();
    }

    /** Konto zaproszonego pracownika z hasłem, żeby zalogować się jako on. */
    private Cookie loginEmployee() throws Exception {
        String userId = jdbc.queryForObject("select user_id from staff_employees where id = ?::uuid", String.class,
                employee);
        jdbc.update("update users set password_hash = ?, password_change_required = false where id = ?::uuid",
                passwordEncoder.encode("haslo-pracownika"), userId);
        return loginUser(userId);
    }

    private ResultActions rules(int rounding, int cooldown, String approver) throws Exception {
        return send(owner, put(staff("/time/settings/rules")), "{\"roundingMinutes\":" + rounding
                + ",\"punchCooldownSeconds\":" + cooldown + ",\"finalApprover\":\"" + approver + "\"}");
    }

    @Test
    void lateArrivalIsBalancedAndAttentionCountsOpenDays() throws Exception {
        // Licznik w menu liczy ostatnie 31 dni do dziś: wczoraj spóźnienie i dłuższe zostanie czekają na reakcję.
        // W zamknięte święto zmiany nie da się ułożyć (409), więc bierzemy ostatni dzień przed dziś, który nim nie jest.
        // Dzień testowy (DAY) ma zmianę z setUp, a od 1.12.2026 też leży w tym oknie: licznik sprawdzamy na końcu, gdy
        // DAY jest już zrównoważony, a „wczoraj” go pomija.
        java.time.LocalDate open = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).minusDays(1);
        while (com.intermanage.backend.staff.component.ScheduleCalendar.holiday(open) != null
                || open.toString().equals(DAY)) {
            open = open.minusDays(1);
        }
        String yesterday = open.toString();
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department + "\",\"month\":\""
                + yesterday.substring(0, 7) + "\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\""
                + yesterday + "\",\"start\":\"06:00\",\"end\":\"14:00\",\"storeId\":null}]}")
                .andExpect(status().isOk());
        for (String time : List.of("07:00", "15:00")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\""
                    + yesterday + "T" + time + ":00\"}").andExpect(status().isNoContent());
        }

        simulate("07:00");
        simulate("15:00");
        day().andExpect(jsonPath("$.rows[0].days[0].shortfall").value(60))
                .andExpect(jsonPath("$.rows[0].days[0].pending").value(60));

        String body = "{\"employeeId\":\"" + employee + "\",\"kind\":\"BALANCE\",\"start\":\"" + DAY
                + "T00:00:00\",\"end\":\"2026-12-02T00:00:00\",\"decision\":\"OFFSET\"}";
        send(owner, post(staff("/time/decisions?departmentId=" + department)), body).andExpect(status().isOk());
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(480))
                .andExpect(jsonPath("$.rows[0].days[0].shortfall").value(0))
                .andExpect(jsonPath("$.rows[0].days[0].pending").value(0))
                .andExpect(jsonPath("$.rows[0].days[0].overtime").value(0));
        // Drugi raz nie ma już czego równoważyć.
        send(owner, post(staff("/time/decisions?departmentId=" + department)), body).andExpect(status().isConflict());

        send(owner, get(staff("/time/attention")), null)
                .andExpect(jsonPath("$.departments[0].departmentId").value(department))
                .andExpect(jsonPath("$.departments[0].count").value(1));
    }

    /**
     * Wyjście wczoraj o 14:00 i wejście dziś o 6:00 dzieli 16 h, więc to jeden ciąg odbić. Widok samego dnia wczytywał
     * odbicia od 16 h przed dniem, czyli bez wczorajszego wejścia: wczorajsze wyjście stawało się wejściem, a dzisiejsze
     * wejście jego wyjściem, i dzień zostawał bez wejścia z całą zmianą jako brakiem.
     */
    @Test
    void dayAfterEarlyShiftKeepsItsEntry() throws Exception {
        String previous = java.time.LocalDate.parse(DAY).minusDays(1).toString();
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department + "\",\"month\":\""
                + previous.substring(0, 7) + "\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\""
                + previous + "\",\"start\":\"06:00\",\"end\":\"14:00\",\"storeId\":null}]}")
                .andExpect(status().isOk());
        for (String time : List.of("06:00", "14:00")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\"" + previous
                    + "T" + time + ":00\"}").andExpect(status().isNoContent());
        }
        simulate("06:00");
        simulate("14:00");
        day().andExpect(jsonPath("$.rows[0].days[0].punches", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].days[0].punches[0].at").value(DAY + "T06:00:00"))
                .andExpect(jsonPath("$.rows[0].days[0].worked").value(480))
                .andExpect(jsonPath("$.rows[0].days[0].shortfall").value(0))
                .andExpect(jsonPath("$.rows[0].days[0].missingExit").value(false));
    }

    @Test
    void readerPunchesWithCardAndKey() throws Exception {
        String settings = send(owner, post(staff("/time/settings/readers")), "{\"name\":\"Wejście\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(settings, "$.readers[0].token");
        send(owner, put(staff("/time/settings/cards/" + employee)), "{\"cardUid\":\"04:a2:b3:c4\"}")
                .andExpect(status().isOk());
        send(owner, get(staff("/time/settings")), null)
                .andExpect(jsonPath("$.readers[0].token").doesNotExist())
                .andExpect(jsonPath("$.cards[0].cardUid").value("04A2B3C4"));

        reader(token, "04A2B3C4", "2026-12-01T04:58:00Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.direction").value("IN"));
        reader(token, "04A2B3C4", "2026-12-01T13:02:00Z").andExpect(status().isOk())
                .andExpect(jsonPath("$.direction").value("OUT"));
        day().andExpect(jsonPath("$.rows[0].days[0].punches[0].source").value("READER"))
                .andExpect(jsonPath("$.rows[0].days[0].punches[0].at").value("2026-12-01T05:58:00"));

        reader("zly-klucz", "04A2B3C4", null).andExpect(status().isForbidden());
        reader(token, "FFFF", null).andExpect(status().isNotFound());

        mvc.perform(get("/api/time-clock/reader").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readerName").value("Wejście"))
                .andExpect(jsonPath("$.storeId").value(store));
        mvc.perform(get("/api/time-clock/reader")).andExpect(status().isForbidden());

        String readerId = JsonPath.read(settings, "$.readers[0].id");
        send(owner, delete(staff("/time/settings/readers/" + readerId)), null).andExpect(status().isOk());
        reader(token, "04A2B3C4", null).andExpect(status().isForbidden());
        mvc.perform(get("/api/time-clock/reader").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    /**
     * Powtórzone przyłożenie karty psuje parę wejście–wyjście (dzień zostaje bez wyjścia), więc właściciel usuwa każde
     * odbicie, także z czytnika. To znacznik: przywrócenie oddaje stan sprzed usunięcia.
     */
    @Test
    void ownerRemovesRepeatedReaderPunchAndRestoresIt() throws Exception {
        String settings = send(owner, post(staff("/time/settings/readers")), "{\"name\":\"Wejście\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(settings, "$.readers[0].token");
        send(owner, put(staff("/time/settings/cards/" + employee)), "{\"cardUid\":\"0CC1\"}")
                .andExpect(status().isOk());
        reader(token, "0CC1", "2026-12-01T04:58:00Z").andExpect(status().isOk());
        String repeated = reader(token, "0CC1", "2026-12-01T05:30:00Z").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String repeatedId = JsonPath.read(repeated, "$.punchId");
        reader(token, "0CC1", "2026-12-01T05:31:00Z").andExpect(status().isOk());
        reader(token, "0CC1", "2026-12-01T13:02:00Z").andExpect(status().isOk());
        reader(token, "0CC1", "2026-12-01T13:30:00Z").andExpect(status().isOk());
        day().andExpect(jsonPath("$.rows[0].days[0].punches.length()").value(5));

        send(owner, delete(staff("/time/punches/" + repeatedId)), null).andExpect(status().isNoContent());
        day().andExpect(jsonPath("$.rows[0].days[0].punches.length()").value(4));
        send(owner, delete(staff("/time/punches/" + repeatedId)), null).andExpect(status().isNotFound());

        send(owner, post(staff("/time/punches/" + repeatedId + "/restore")), null).andExpect(status().isNoContent());
        day().andExpect(jsonPath("$.rows[0].days[0].punches.length()").value(5));
        send(owner, post(staff("/time/punches/" + repeatedId + "/restore")), null).andExpect(status().isNotFound());
    }

    /** Dwa odbicia o tej samej chwili nie znikają z karty: są w odbiciach dnia, więc da się je usunąć. */
    @Test
    void punchesAtSameMomentStayVisible() throws Exception {
        simulate("04:00");
        simulate("04:00");
        simulate("15:00");
        day().andExpect(jsonPath("$.rows[0].days[0].punches.length()").value(3))
                .andExpect(jsonPath("$.rows[0].days[0].openSince").value(DAY + "T15:00:00"));
    }

    /** Odbicie z kiosku i przerwa idą od razu do strumienia na żywo sklepu (Czas pracy i pulpit bez czekania). */
    @Test
    void kioskPunchIsSentLiveToItsStore() throws Exception {
        String settings = send(owner, post(staff("/time/settings/readers")), "{\"name\":\"Kiosk\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(settings, "$.readers[0].token");
        send(owner, put(staff("/time/settings/cards/" + employee)), "{\"cardUid\":\"0AC7\"}")
                .andExpect(status().isOk());
        MvcResult stream = mvc.perform(get("/api/stores/" + store + "/live").cookie(owner))
                .andExpect(request().asyncStarted()).andReturn();

        reader(token, "0AC7", "2026-12-01T04:58:00Z").andExpect(status().isOk());
        awaitContent(stream, "\"direction\":\"IN\"");
        String exit = reader(token, "0AC7", "2026-12-01T09:00:00Z").andReturn().getResponse().getContentAsString();
        awaitContent(stream, "\"direction\":\"OUT\"");
        mvc.perform(post("/api/time-clock/punches/" + JsonPath.read(exit, "$.punchId") + "/break")
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        awaitContent(stream, "\"action\":\"break\"");
        assertThat(stream.getResponse().getContentAsString()).contains("\"topic\":\"staff-time\"")
                .contains("\"employeeId\":\"" + employee + "\"").doesNotContain("Jan ");
    }

    private void awaitContent(MvcResult stream, String text) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!stream.getResponse().getContentAsString().contains(text) && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
        }
        assertThat(stream.getResponse().getContentAsString()).contains(text);
    }

    /** Kiosk po wyjściu pyta o przerwę: jedna na dzień pracy, powrót kończy ją zwykłym odbiciem. */
    @Test
    void kioskTurnsExitIntoBreakOncePerDay() throws Exception {
        String settings = send(owner, post(staff("/time/settings/readers")), "{\"name\":\"Kiosk\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(settings, "$.readers[0].token");
        send(owner, put(staff("/time/settings/cards/" + employee)), "{\"cardUid\":\"0AB1\"}")
                .andExpect(status().isOk());

        String entry = reader(token, "0AB1", "2026-12-01T04:58:00Z")
                .andExpect(jsonPath("$.breakAvailable").value(false)).andReturn().getResponse().getContentAsString();
        String entryId = JsonPath.read(entry, "$.punchId");
        String exit = reader(token, "0AB1", "2026-12-01T09:00:00Z").andExpect(jsonPath("$.direction").value("OUT"))
                .andExpect(jsonPath("$.breakAvailable").value(true))
                .andReturn().getResponse().getContentAsString();
        String exitId = JsonPath.read(exit, "$.punchId");

        mvc.perform(post("/api/time-clock/punches/" + entryId + "/break").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/time-clock/punches/" + exitId + "/break").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        reader(token, "0AB1", "2026-12-01T09:30:00Z").andExpect(jsonPath("$.direction").value("IN"))
                .andExpect(jsonPath("$.breakEnded").value(true));
        reader(token, "0AB1", "2026-12-01T13:02:00Z").andExpect(jsonPath("$.direction").value("OUT"))
                .andExpect(jsonPath("$.breakAvailable").value(false));
        day().andExpect(jsonPath("$.rows[0].days[0].punches[1].breakStart").value(true))
                .andExpect(jsonPath("$.rows[0].days[0].punches[2].breakStart").value(false));
    }

    /**
     * Karta ewidencji i zestawienia miesiąca: dzień, który minął, ma czas z odbić, w tym pora nocna (5-6). Excel i
     * plik R2Płatnika wskazują pracownika numerem karty RCP nadanym przy zakładaniu, a godziny Excel ma dziesiętne.
     */
    @Test
    void monthlySheetPrintsCardAndExportsHoursWithRcpNumber() throws Exception {
        String past = "2026-11-02";
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-11\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"" + past
                + "\",\"start\":\"05:00\",\"end\":\"13:00\",\"storeId\":null}]}")
                .andExpect(status().isOk());
        for (String time : List.of("05:00", "13:00")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\"" + past + "T"
                    + time + ":00\"}").andExpect(status().isNoContent());
        }
        Integer rcp = jdbc.queryForObject("select rcp_number from staff_employees where id = ?::uuid", Integer.class,
                employee);
        assertThat(rcp).isGreaterThan(1000);
        send(owner, get(staff("/time/settings")), null).andExpect(jsonPath("$.cards[0].rcpNumber").value(rcp));

        send(owner, get(staff("/time/sheet/pdf?departmentId=" + department + "&month=2026-11&employeeId=" + employee)),
                null).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));
        send(owner, get(staff("/time/sheet/pdf?departmentId=" + department + "&month=2026-11&employeeId="
                + UUID.randomUUID())), null).andExpect(status().isNotFound());

        byte[] xlsx = send(owner, get(staff("/time/sheet/xlsx?month=2026-11")), null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String sheet = sheetXml(xlsx);
        assertThat(sheet).contains("<v>" + rcp + "</v>").contains("<v>8</v>").contains("<v>1</v>");

        // Plik dla R2Płatnika: godziny zaliczone takie jak wejście i wyjście.
        String rcpFile = send(owner, get(staff("/time/sheet/rcp?month=2026-11")), null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.Charset.forName("windows-1250"));
        assertThat(rcpFile).isEqualTo(rcp + ";02-11-2026;5:00;13:00;5:00;13:00;\r\n");

        String timeOnly = createRole("{\"STAFF_TIME\":\"VIEW\"}");
        Cookie viewer = loginUser(user(timeOnly));
        send(viewer, get(staff("/time/sheet/rcp?month=2026-11")), null).andExpect(status().isOk());
        send(viewer, get(staff("/time/sheet/pdf?departmentId=" + department + "&month=2026-11")), null)
                .andExpect(status().isOk());
        send(loginUser(user(createRole("{\"SALES\":\"VIEW\"}"))), get(staff("/time/sheet/xlsx?month=2026-11")),
                null).andExpect(status().isForbidden());
    }

    private static String sheetXml(byte[] xlsx) throws Exception {
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(xlsx))) {
            for (java.util.zip.ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    return new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("Brak arkusza w pliku");
    }

    @Test
    void decisionsNeedTimePermissionAndOwnDepartment() throws Exception {
        simulate("05:30");
        simulate("14:00");
        String viewer = createRole("{\"STAFF_TIME\":\"VIEW\"}");
        Cookie viewerCookie = loginUser(user(viewer));
        send(viewerCookie, get(staff("/time?departmentId=" + department + "&from=" + DAY + "&to=" + DAY)), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canDecide").value(false))
                .andExpect(jsonPath("$.canSimulate").value(false));
        send(viewerCookie, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\"}")
                .andExpect(status().isForbidden());

        String editor = createRole("{\"STAFF_TIME\":\"EDIT\"}");
        Cookie editorCookie = loginUser(user(editor));
        send(editorCookie, post(staff("/time/decisions?departmentId=" + department)), decision("OVERTIME", "05:30",
                "06:00", "EMPLOYER_ORDER")).andExpect(status().isForbidden());

        String none = createRole("{\"SALES\":\"VIEW\"}");
        send(loginUser(user(none)), get(staff("/time?departmentId=" + department + "&from=" + DAY + "&to=" + DAY)),
                null).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from staff_time_decisions where employee_id = ?::uuid",
                Long.class, employee)).isZero();
    }

    /**
     * Saldo okresu w grafiku: za dzień, który minął, liczy się karta (praca i zatwierdzone nadgodziny), a godzina ponad
     * 8 h to nadgodziny dobowe poza saldem. Nadwyżka z listopada obniża cel grudnia.
     */
    @Test
    void scheduleBalanceUsesTimeCardsOfPastDays() throws Exception {
        String past = "2026-11-02";
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-11\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"" + past
                + "\",\"start\":\"06:00\",\"end\":\"12:00\",\"storeId\":null}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].periodMinutes").value(360 + 480));
        for (String time : List.of("05:00", "14:00")) {
            send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\"" + past + "T"
                    + time + ":00\"}").andExpect(status().isNoContent());
        }
        for (String[] segment : List.of(new String[] {"05:00", "06:00"}, new String[] {"12:00", "14:00"})) {
            send(owner, post(staff("/time/decisions?departmentId=" + department)), "{\"employeeId\":\"" + employee
                    + "\",\"kind\":\"OVERTIME\",\"start\":\"" + past + "T" + segment[0] + ":00\",\"end\":\"" + past
                    + "T" + segment[1] + ":00\",\"decision\":\"EMPLOYER_ORDER\"}").andExpect(status().isOk());
        }
        // Zmiana z setUp w dniu testowym (DAY) też już minęła (zegar serwisu stoi po niej): odbita jak w grafiku.
        simulate("06:00");
        simulate("14:00");

        String november = send(owner, get(staff("/schedule?departmentId=" + department + "&month=2026-11")), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].periodMinutes").value(480 + 480))
                .andExpect(jsonPath("$.rows[0].monthMinutes").value(480))
                .andExpect(jsonPath("$.rows[0].dailyOvertimeMinutes").value(60))
                .andExpect(jsonPath("$.rows[0].actualUntil").isNotEmpty())
                .andExpect(jsonPath("$.rows[0].carriedMinutes").isEmpty())
                .andReturn().getResponse().getContentAsString();
        List<String> messages = JsonPath.read(november, "$.rows[0].warnings[*].message");
        assertThat(messages).anyMatch(message -> message.startsWith("Nadgodziny dobowe do odebrania: 1 h"));
        int novemberNorm = JsonPath.read(november, "$.rows[0].monthNormMinutes");
        int periodNorm = JsonPath.read(november, "$.rows[0].periodNormMinutes");

        String december = send(owner, get(staff("/schedule?departmentId=" + department + "&month=2026-12")), null)
                .andReturn().getResponse().getContentAsString();
        int decemberNorm = JsonPath.read(december, "$.rows[0].monthNormMinutes");
        int carried = JsonPath.read(december, "$.rows[0].carriedMinutes");
        // Listopad w toku nie przenosi niedoboru (zakończony przenosi całe saldo), a pusty styczeń nie zrzuca wymiaru.
        assertThat(carried).isEqualTo(java.time.YearMonth.now(com.intermanage.backend.common.component.StoreTime.ZONE)
                .isAfter(java.time.YearMonth.of(2026, 11)) ? 480 - novemberNorm : 0);
        assertThat((int) JsonPath.read(december, "$.rows[0].monthTargetMinutes")).isEqualTo(decemberNorm - carried);

        // Saldo do okna decyzji w Czasie pracy liczy się tak samo.
        send(owner, get(staff("/time/balance?employeeId=" + employee + "&date=" + past)), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workedMinutes").value(960))
                .andExpect(jsonPath("$.normMinutes").value(periodNorm))
                .andExpect(jsonPath("$.toCompensateMinutes").value(60))
                .andExpect(jsonPath("$.dailyLimitMinutes").value(480));

        // Czas wolny na wniosek rozlicza godzinę za godzinę i liczy się do wymiaru jak praca.
        timeOff(60, "EMPLOYEE").andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].timeOffMinutes").value(60))
                .andExpect(jsonPath("$.rows[0].toCompensateMinutes").value(0))
                .andExpect(jsonPath("$.rows[0].periodMinutes").value(960 + 60))
                .andExpect(jsonPath("$.rows[0].cells[0].timeOffMinutes").value(60))
                .andExpect(jsonPath("$.rows[0].cells[0].timeOffInitiative").value("EMPLOYEE"));
        // Z inicjatywy pracodawcy półtorej godziny za godzinę: 60 minut rozlicza 40.
        timeOff(60, "EMPLOYER").andExpect(jsonPath("$.rows[0].toCompensateMinutes").value(20));
        timeOff(null, null).andExpect(jsonPath("$.rows[0].toCompensateMinutes").value(60))
                .andExpect(jsonPath("$.rows[0].timeOffMinutes").value(0));
        Integer removed = jdbc.queryForObject(
                "select count(*) from staff_overtime_time_off where employee_id = ?::uuid and deleted_at is not null",
                Integer.class, employee);
        assertThat(removed).isEqualTo(2);

        // W dzień wolny W5 czasu wolnego za nadgodziny się nie wpisuje.
        send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"2026-12-02"
                + "\",\"start\":null,\"end\":null,\"storeId\":null,\"dayOff\":\"W5\"}]}").andExpect(status().isOk());
        send(owner, put(staff("/schedule/time-off")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"employeeId\":\"" + employee
                + "\",\"date\":\"2026-12-02\",\"minutes\":60,\"initiative\":\"EMPLOYEE\"}")
                .andExpect(status().isConflict());
    }

    /**
     * Zlecenie u własnego pracodawcy ma osobny wiersz grafiku: jego godziny nie wchodzą do wymiaru umowy o pracę, dzień
     * z obiema umowami daje ostrzeżenie, a odbicia w godzinach zlecenia nie są nadgodzinami w karcie.
     */
    @Test
    void mandateHoursHaveOwnRow() throws Exception {
        civilShift("14:00", "18:00").andExpect(status().isBadRequest());
        send(owner, post(staff("/records/" + employee + "/contracts")),
                "{\"kind\":\"MANDATE\",\"startDate\":\"2026-01-01\",\"fteNumerator\":1,\"fteDenominator\":1,"
                        + "\"fixedTermExempt\":false}")
                .andExpect(status().isOk());
        String body = civilShift("14:00", "18:00").andExpect(status().isOk())
                .andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].civil").value(false))
                .andExpect(jsonPath("$.rows[0].monthMinutes").value(480))
                .andExpect(jsonPath("$.rows[1].civil").value(true))
                .andExpect(jsonPath("$.rows[1].monthMinutes").value(240))
                .andExpect(jsonPath("$.rows[1].cells[0].start").value("14:00"))
                .andReturn().getResponse().getContentAsString();
        List<String> messages = JsonPath.read(body, "$.rows[0].warnings[*].message");
        assertThat(messages).anyMatch(message -> message.startsWith("Umowa o pracę i zlecenie tego dnia: razem 12 h"));
        // Ta sama osoba: obsada liczy ją raz.
        List<Integer> counts = JsonPath.read(body, "$.positions[0].counts");
        assertThat(counts.getFirst()).isEqualTo(1);

        civilShift("13:00", "15:00").andExpect(status().isConflict());

        simulate("06:00");
        simulate("18:00");
        day().andExpect(jsonPath("$.rows[0].days[0].worked").value(480))
                .andExpect(jsonPath("$.rows[0].days[0].pending").value(0))
                .andExpect(jsonPath("$.rows[0].days[0].civilStart").value(DAY + "T14:00:00"));
    }

    /** Wynagrodzenia w grafiku: tylko w dziale, który je liczy, ze stawką od miesiąca. */
    @Test
    void payIsShownOnlyWhenDepartmentCountsIt() throws Exception {
        rate("30.00").andExpect(status().isConflict());
        send(owner, put(staff("/schedule/settings/" + department)),
                "{\"managerIds\":[],\"minimums\":[],\"payEnabled\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.payEnabled").value(true));
        rate("30.00").andExpect(status().isOk())
                .andExpect(jsonPath("$.showsPay").value(true))
                .andExpect(jsonPath("$.rows[0].hourlyRate").value(30.0))
                .andExpect(jsonPath("$.rows[0].pay").value(240.0));
        // Stawka od grudnia nie dotyczy listopada.
        send(owner, get(staff("/schedule?departmentId=" + department + "&month=2026-11")), null)
                .andExpect(jsonPath("$.rows[0].hourlyRate").isEmpty());
        send(owner, put(staff("/schedule/settings/" + department)),
                "{\"managerIds\":[],\"minimums\":[],\"payEnabled\":false}").andExpect(status().isOk());
        send(owner, get(staff("/schedule?departmentId=" + department + "&month=2026-12")), null)
                .andExpect(jsonPath("$.showsPay").value(false))
                .andExpect(jsonPath("$.rows[0].pay").isEmpty());
    }

    private ResultActions rate(String rate) throws Exception {
        return send(owner, put(staff("/schedule/rates")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"employeeId\":\"" + employee + "\",\"civil\":false,\"rate\":" + rate + "}");
    }

    private ResultActions civilShift(String start, String end) throws Exception {
        return send(owner, put(staff("/schedule/entries")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"changes\":[{\"employeeId\":\"" + employee + "\",\"date\":\"" + DAY
                + "\",\"start\":\"" + start + "\",\"end\":\"" + end + "\",\"storeId\":null,\"civil\":true}]}");
    }

    private ResultActions timeOff(Integer minutes, String initiative) throws Exception {
        return send(owner, put(staff("/schedule/time-off")), "{\"departmentId\":\"" + department
                + "\",\"month\":\"2026-12\",\"employeeId\":\"" + employee + "\",\"date\":\"" + DAY + "\",\"minutes\":"
                + minutes + ",\"initiative\":" + (initiative == null ? "null" : "\"" + initiative + "\"") + "}");
    }

    private ResultActions day() throws Exception {
        return send(owner, get(staff("/time?departmentId=" + department + "&from=" + DAY + "&to=" + DAY)), null);
    }

    private void simulate(String time) throws Exception {
        send(owner, post(staff("/time/punches")), "{\"employeeId\":\"" + employee + "\",\"at\":\"" + DAY + "T"
                + time + ":00\"}").andExpect(status().isNoContent());
    }

    private ResultActions decide(String kind, String start, String end, String decision) throws Exception {
        return send(owner, post(staff("/time/decisions?departmentId=" + department)),
                decision(kind, start, end, decision));
    }

    private String decision(String kind, String start, String end, String decision) {
        return "{\"employeeId\":\"" + employee + "\",\"kind\":\"" + kind + "\",\"start\":\"" + DAY + "T" + start
                + ":00\",\"end\":\"" + DAY + "T" + end + ":00\",\"decision\":\"" + decision + "\"}";
    }

    private ResultActions reader(String token, String card, String at) throws Exception {
        return mvc.perform(post("/api/time-clock/punches").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"cardUid\":\"" + card + "\"" + (at == null ? "" : ",\"punchedAt\":\"" + at + "\"") + "}"));
    }

    private String invite() throws Exception {
        String login = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String json = send(owner, post(staff("/employees")), "{\"displayName\":\"Jan " + login + "\",\"email\":\""
                + login + "@sklep.pl\",\"positionId\":\"" + position + "\",\"shifts\":[]}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private String staff(String suffix) {
        return "/api/stores/" + store + "/staff" + suffix;
    }

    private String createRole(String permissions) throws Exception {
        String json = "{\"id\":\"" + TestRanks.role(jdbc, permissions) + "\"}";
        return JsonPath.read(json, "$.id");
    }

    private String createStore(String storeNip) throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = send(owner, post("/api/settings/stores"), "{\"number\":\"" + number + "\",\"name\":\"Sklep "
                + number + "\",\"nip\":\"" + storeNip + "\",\"active\":true}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    /** Losowy NIP z poprawną sumą kontrolną. */
    private static String randomNip() {
        int[] weights = {6, 5, 7, 2, 3, 4, 5, 6, 7};
        while (true) {
            StringBuilder digits = new StringBuilder();
            int sum = 0;
            for (int weight : weights) {
                int digit = ThreadLocalRandom.current().nextInt(1, 10);
                digits.append(digit);
                sum += digit * weight;
            }
            if (sum % 11 != 10) {
                return digits.append(sum % 11).toString();
            }
        }
    }

    private String user(String roleId) {
        String username = "konto" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, store);
        return userId;
    }

    private Cookie loginUser(String userId) throws Exception {
        String username = jdbc.queryForObject("select username from users where id = ?::uuid", String.class, userId);
        return login(username, "haslo-pracownika");
    }

    private ResultActions send(Cookie cookie, MockHttpServletRequestBuilder request, String body) throws Exception {
        request = request.cookie(cookie).with(csrf());
        return mvc.perform(body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
