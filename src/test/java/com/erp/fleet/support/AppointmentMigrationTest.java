package com.erp.fleet.support;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AppointmentMigrationTest {

    @Test
    void installsBothVehicleAndAppointmentChangesOnACleanDatabase() throws SQLException {
        String url = newDatabase();
        Flyway latest = flyway(url, "9");

        assertEquals(9, latest.migrate().migrationsExecuted);
        latest.validate();
        assertAppointmentSchema(url);
    }

    @Test
    void upgradesFromV8WithoutChangingTheExistingV7ChecksumOrVehicleData() throws SQLException {
        String url = newDatabase();
        assertEquals(8, flyway(url, "8").migrate().migrationsExecuted);
        int vehicleMigrationChecksum = vehicleMigrationChecksum(url);
        UUID vehicle = UUID.randomUUID();
        try (var connection = ownerConnection(url);
             var insert = connection.prepareStatement("""
                     INSERT INTO vehicles (id, tenant_id, customer_id, plate, image_url)
                     VALUES (?, ?, ?, 'ABC-123', 'https://example.test/vehicle.png')
                     """)) {
            insert.setObject(1, vehicle);
            insert.setObject(2, UUID.randomUUID());
            insert.setObject(3, UUID.randomUUID());
            insert.executeUpdate();
        }

        Flyway latest = flyway(url, "9");
        assertEquals(1, latest.migrate().migrationsExecuted);
        latest.validate();

        assertEquals(vehicleMigrationChecksum, vehicleMigrationChecksum(url));
        try (var connection = ownerConnection(url);
             var query = connection.prepareStatement("SELECT image_url FROM vehicles WHERE id = ?")) {
            query.setObject(1, vehicle);
            try (var rows = query.executeQuery()) {
                rows.next();
                assertEquals("https://example.test/vehicle.png", rows.getString(1));
            }
        }
        assertAppointmentSchema(url);
    }

    private static Flyway flyway(String url, String target) {
        return Flyway.configure()
                .dataSource(url, EmbeddedPostgresSupport.ownerUser(), EmbeddedPostgresSupport.ownerPassword())
                .placeholders(Map.of("appRolePassword", EmbeddedPostgresSupport.appPassword(),
                        "platformRolePassword", EmbeddedPostgresSupport.platformPassword()))
                .target(target)
                .load();
    }

    private static String newDatabase() throws SQLException {
        String name = "fleet_migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = EmbeddedPostgresSupport.openOwnerConnection(); var stmt = connection.createStatement()) {
            stmt.execute("CREATE DATABASE " + name);
        }
        String clusterUrl = EmbeddedPostgresSupport.jdbcUrl();
        return clusterUrl.substring(0, clusterUrl.lastIndexOf('/') + 1) + name;
    }

    private static Connection ownerConnection(String url) throws SQLException {
        return DriverManager.getConnection(url, EmbeddedPostgresSupport.ownerUser(), EmbeddedPostgresSupport.ownerPassword());
    }

    private static int vehicleMigrationChecksum(String url) throws SQLException {
        try (var connection = ownerConnection(url); var stmt = connection.createStatement();
             var rows = stmt.executeQuery("SELECT script, checksum FROM flyway_schema_history WHERE version = '7'")) {
            rows.next();
            assertEquals("V7__vehicle_image_url.sql", rows.getString(1));
            return rows.getInt(2);
        }
    }

    private static void assertAppointmentSchema(String url) throws SQLException {
        try (var connection = ownerConnection(url); var stmt = connection.createStatement();
             var rows = stmt.executeQuery("""
                     SELECT to_regclass('workshop_bays'), to_regclass('appointment_email_outbox'),
                            (SELECT count(*) FROM information_schema.columns
                             WHERE table_name = 'appointments' AND column_name IN ('bay_number', 'technician_id'))
                     """)) {
            rows.next();
            assertNotNull(rows.getString(1));
            assertNotNull(rows.getString(2));
            assertEquals(2, rows.getInt(3));
        }
    }
}
