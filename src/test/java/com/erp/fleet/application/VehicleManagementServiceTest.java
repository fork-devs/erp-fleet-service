package com.erp.fleet.application;

import com.erp.fleet.application.dto.result.VehicleResult;
import com.erp.fleet.application.service.VehicleManagementService;
import com.erp.fleet.domain.model.Customer;
import com.erp.fleet.domain.model.CustomerStatus;
import com.erp.fleet.domain.model.ValidationStatus;
import com.erp.fleet.domain.model.Vehicle;
import com.erp.fleet.domain.port.CustomerRepositoryPort;
import com.erp.fleet.domain.port.UnitOfWork;
import com.erp.fleet.domain.port.VehicleRepositoryPort;
import com.erp.fleet.domain.valueobject.CustomerId;
import com.erp.fleet.domain.valueobject.DocNumber;
import com.erp.fleet.domain.valueobject.Plate;
import com.erp.fleet.domain.valueobject.TenantId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VehicleManagementServiceTest {

    @Mock private VehicleRepositoryPort vehicleRepository;
    @Mock private CustomerRepositoryPort customerRepository;
    @Mock private UnitOfWork unitOfWork;

    private VehicleManagementService service;
    private final UUID tenantUuid = UUID.randomUUID();
    private final TenantId tenantId = new TenantId(tenantUuid);

    @BeforeEach
    void setUp() {
        lenient().when(unitOfWork.callInTransaction(any())).thenAnswer(inv -> {
            Supplier<?> s = inv.getArgument(0);
            return s.get();
        });
        service = new VehicleManagementService(vehicleRepository, customerRepository, unitOfWork);
    }

    @Test
    @DisplayName("Should batch-enrich vehicles with owner name and phone without N+1 queries")
    void shouldBatchEnrichVehiclesWithOwnerSummary() {
        CustomerId c1 = CustomerId.generate();
        CustomerId c2 = CustomerId.generate();
        Customer owner1 = new Customer(c1, tenantId, "Luis Paredes", "luis@example.com", "+51 999111222",
                DocNumber.of("44556677", "DNI"), ValidationStatus.PENDING, CustomerStatus.ACTIVE, Instant.now());
        Customer owner2 = new Customer(c2, tenantId, "Maria Quispe", "maria@example.com", "+51 988777666",
                DocNumber.of("77889900", "DNI"), ValidationStatus.PENDING, CustomerStatus.ACTIVE, Instant.now());

        Vehicle v1 = Vehicle.create(tenantId, c1, Plate.of("ABC-123"), "Mazda", "CX-30", 2023, null);
        Vehicle v2 = Vehicle.create(tenantId, c1, Plate.of("DEF-456"), "Mazda", "CX-30", 2024, null);
        Vehicle v3 = Vehicle.create(tenantId, c2, Plate.of("GHI-789"), "Toyota", "Corolla", 2022, null);

        when(vehicleRepository.findAllByTenantId(tenantId)).thenReturn(List.of(v1, v2, v3));
        when(customerRepository.findAllByIds(any(), eq(tenantId))).thenReturn(List.of(owner1, owner2));

        List<VehicleResult> results = service.listAll(tenantUuid);

        assertThat(results).hasSize(3);
        assertThat(results.get(0).customerName()).isEqualTo("Luis Paredes");
        assertThat(results.get(0).customerPhone()).isEqualTo("+51 999111222");
        assertThat(results.get(1).customerName()).isEqualTo("Luis Paredes");
        assertThat(results.get(2).customerName()).isEqualTo("Maria Quispe");
        verify(customerRepository, times(1)).findAllByIds(any(), eq(tenantId));
        verify(customerRepository, never()).findById(any(), any());
    }

    @Test
    @DisplayName("Should include owner name and phone on getById")
    void shouldIncludeOwnerOnGetById() {
        CustomerId c1 = CustomerId.generate();
        Customer owner1 = new Customer(c1, tenantId, "Luis Paredes", "luis@example.com", "+51 999111222",
                DocNumber.of("44556677", "DNI"), ValidationStatus.PENDING, CustomerStatus.ACTIVE, Instant.now());
        Vehicle v1 = Vehicle.create(tenantId, c1, Plate.of("ABC-123"), "Mazda", "CX-30", 2023, null);

        when(vehicleRepository.findById(v1.getId(), tenantId)).thenReturn(Optional.of(v1));
        when(customerRepository.findById(c1, tenantId)).thenReturn(Optional.of(owner1));

        VehicleResult result = service.getById(v1.getId().getValue(), tenantUuid);

        assertThat(result.customerName()).isEqualTo("Luis Paredes");
        assertThat(result.customerPhone()).isEqualTo("+51 999111222");
    }
}
