@US23 @EP09 @erp-fleet-service
# User Story: US23 - Operate offline in service bay and synchronize fleet/appointment changes upon network recovery
Feature: Offline-First Fleet Synchronization, Delta Sync, and Idempotency Contract
  As a service advisor or mobile client operating with intermittent connectivity
  I want queued vehicle and appointment mutations to replay idempotently and support delta sync and optimistic ETags
  So that fleet and appointment records stay consistent across offline and online states

  Background:
    Given the "erp-fleet-service" REST API is available at "/api/v1"

  @US23 @happy-path @CA1
  # User Story: US23 CA1 - Incremental delta sync for appointments and vehicles
  Scenario: Mobile client performs incremental delta sync for appointments and vehicles using updatedSince
    Given an authenticated customer with local cache synced at "2026-12-01T10:00:00Z"
    When the mobile client sends a "GET" request to "/api/v1/appointments/me?updatedSince=2026-12-01T10:00:00Z"
    And a "GET" request to "/api/v1/vehicles/me?updatedSince=2026-12-01T10:00:00Z"
    Then both responses should have status code 200
    And both responses should include the "X-Server-Time" ISO-8601 UTC header

  @US23 @happy-path @CA2
  # User Story: US23 CA2 - Replay offline-queued appointment creation idempotently
  Scenario: Replaying an offline-queued appointment creation with Idempotency-Key succeeds without duplication
    Given an authenticated user with a valid appointment payload and idempotency key "fleet-appt-sync-001"
    When the mobile client sends a "POST" request to "/api/v1/appointments" with header "Idempotency-Key: fleet-appt-sync-001"
    Then the response status code should be 201
    When the mobile client retries the exact same request with header "Idempotency-Key: fleet-appt-sync-001"
    Then the response status code should be 201
    And the response header "X-Idempotency-Replayed" should equal "true"

  @US23 @negative @CA3
  # User Story: US23 CA3 - Detect version conflict via ETag / If-Match on vehicle or appointment update
  Scenario: Updating a vehicle or appointment with a stale ETag via If-Match returns HTTP 412 Precondition Failed
    Given an existing vehicle "veh-offline-01" with a newer ETag on the server
    When the mobile client sends a "PUT" request to "/api/v1/vehicles/veh-offline-01" with a stale "If-Match" header
    Then the response status code should be 412
