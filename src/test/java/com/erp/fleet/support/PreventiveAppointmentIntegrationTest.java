package com.erp.fleet.support;

import com.erp.fleet.infrastructure.messaging.AppointmentEmailRelay;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.sql.DataSource;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class PreventiveAppointmentIntegrationTest extends AbstractPostgresIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired @Qualifier("platformDataSource") private DataSource platformDataSource;

    private final UUID tenant = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private final UUID vehicle = UUID.randomUUID();
    private final UUID otherVehicle = UUID.randomUUID();
    private final UUID technician = UUID.randomUUID();
    private final UUID otherTechnician = UUID.randomUUID();
    private final Instant start = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
    private String token;

    @BeforeEach
    void createWorkshopFixtures() throws Exception {
        token = auth(tenant, "ADMIN_TALLER");
        try (var connection = EmbeddedPostgresSupport.openOwnerConnection()) {
            var db = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            db.sql("""
                    INSERT INTO customers (id, tenant_id, email, full_name, doc_type, doc_number)
                    VALUES (?, ?, 'fleet@example.test', 'Test customer', 'DNI', '00000123')
                    """).params(customer, tenant).update();
            db.sql("INSERT INTO vehicles (id, tenant_id, customer_id, plate) VALUES (?, ?, ?, 'AAA-001'), (?, ?, ?, 'AAA-002')")
                    .params(vehicle, tenant, customer, otherVehicle, tenant, customer).update();
            db.sql("INSERT INTO workshop_bays (tenant_id, branch_id, number, name) VALUES (?, ?, 1, 'One'), (?, ?, 2, 'Two')")
                    .params(tenant, branch, tenant, branch).update();
            db.sql("""
                    INSERT INTO employee_registrations (tenant_id, branch_id, employee_id, speciality, speciality_name)
                    VALUES (?, ?, ?, 'engine', 'Engine'), (?, ?, ?, 'engine', 'Engine')
                    """).params(tenant, branch, technician, tenant, branch, otherTechnician).update();
        }
    }

    @AfterEach
    void removeNotificationFixtures() throws Exception {
        try (var connection = EmbeddedPostgresSupport.openOwnerConnection();
             var statement = connection.prepareStatement("DELETE FROM appointment_email_outbox WHERE tenant_id = ?")) {
            statement.setObject(1, tenant);
            statement.executeUpdate();
        }
    }

    @Test
    void reservesAllResourcesAndReleasesThemOnCancellation() throws Exception {
        UUID alert = UUID.randomUUID();
        UUID appointment = appointmentId(book(alert, vehicle, 1, technician));

        book(alert, vehicle, 1, technician).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(appointment.toString()));
        book(UUID.randomUUID(), vehicle, 2, otherTechnician).andExpect(status().isConflict());
        book(UUID.randomUUID(), otherVehicle, 1, otherTechnician).andExpect(status().isConflict());
        book(UUID.randomUUID(), otherVehicle, 2, technician).andExpect(status().isConflict());

        mvc.perform(get("/api/v1/appointments/{id}", appointment)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/appointments/{id}", appointment)
                        .header("Authorization", auth(UUID.randomUUID(), "ADMIN_TALLER")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/appointments/resources").param("branchId", branch.toString())
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bays.length()").value(2))
                .andExpect(jsonPath("$.technicians.length()").value(2));
        mvc.perform(get("/api/v1/appointments/resources").param("branchId", branch.toString())
                        .header("Authorization", auth(UUID.randomUUID(), "ADMIN_TALLER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bays.length()").value(0));

        mvc.perform(post("/api/v1/appointments/{id}/cancel", appointment).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        book(UUID.randomUUID(), vehicle, 1, technician).andExpect(status().isOk());
    }

    @Test
    void serializesConcurrentBookingsAndRetriesTheNotificationWithoutDuplicatingIt() throws Exception {
        UUID firstAlert = UUID.randomUUID();
        UUID otherAlert = UUID.randomUUID();
        var ready = new CountDownLatch(2);
        var startTogether = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(concurrentBooking(ready, startTogether, firstAlert, vehicle));
            var second = pool.submit(concurrentBooking(ready, startTogether, otherAlert, otherVehicle));
            ready.await(5, TimeUnit.SECONDS);
            startTogether.countDown();
            assertEquals(List.of(200, 409), List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))
                    .stream().sorted().toList());
        }

        var db = JdbcClient.create(platformDataSource);
        UUID appointment = db.sql("SELECT appointment_id FROM appointment_email_outbox WHERE tenant_id = ?")
                .param(tenant).query(UUID.class).single();

        var attempts = new AtomicInteger();
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/email", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(attempts.incrementAndGet() == 1 ? 503 : 201, -1);
            }
        });
        provider.start();
        try {
            var relay = new AppointmentEmailRelay(platformDataSource,
                    "http://127.0.0.1:" + provider.getAddress().getPort() + "/email", "local-test", "sender@example.test");
            relay.dispatch();
            relay.dispatch();
            assertEquals(1, attempts.get());
            db.sql("UPDATE appointment_email_outbox SET next_attempt = now() WHERE appointment_id = ?")
                    .param(appointment).update();
            relay.dispatch();
            relay.dispatch();
            assertEquals(2, attempts.get());
            assertEquals(1, db.sql("SELECT count(*) FROM appointment_email_outbox WHERE tenant_id = ? AND sent_at IS NOT NULL")
                    .param(tenant).query(Integer.class).single());
        } finally {
            provider.stop(0);
        }
    }

    private Callable<Integer> concurrentBooking(CountDownLatch ready, CountDownLatch startTogether, UUID alert, UUID vehicleId) {
        return () -> {
            ready.countDown();
            if (!startTogether.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent booking did not start");
            }
            return book(alert, vehicleId, 1, technician).andReturn().getResponse().getStatus();
        };
    }

    private ResultActions book(UUID alert, UUID vehicleId, int bay, UUID technicianId) throws Exception {
        String request = """
                {"branchId":"%s","vehicleId":"%s","scheduledStart":"%s","scheduledEnd":"%s",
                 "bayNumber":%d,"technicianId":"%s"}
                """.formatted(branch, vehicleId, start, start.plus(1, ChronoUnit.HOURS), bay, technicianId);
        return mvc.perform(put("/api/v1/appointments/from-alerts/{id}", alert).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(request));
    }

    private static String auth(UUID tenant, String role) {
        return "Bearer " + TestJwksServer.signToken(tenant, List.of(role));
    }

    private static UUID appointmentId(ResultActions response) throws Exception {
        String body = response.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(new ObjectMapper().readTree(body).get("id").asText());
    }
}
