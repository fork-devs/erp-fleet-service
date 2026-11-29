package com.erp.fleet.application.service;

import com.erp.fleet.application.dto.command.ScheduleAppointmentCommand;
import com.erp.fleet.domain.model.Customer;
import com.erp.fleet.domain.model.Vehicle;
import com.erp.fleet.domain.port.AppointmentNotificationPort;
import com.erp.fleet.domain.port.AppointmentRepositoryPort;
import com.erp.fleet.domain.port.CustomerRepositoryPort;
import com.erp.fleet.domain.port.OperatingHoursCheckPort;
import com.erp.fleet.domain.port.UnitOfWork;
import com.erp.fleet.domain.port.VehicleRepositoryPort;
import com.erp.fleet.domain.valueobject.CustomerId;
import com.erp.fleet.domain.valueobject.Plate;
import com.erp.fleet.domain.valueobject.TenantId;
import com.erp.fleet.domain.valueobject.VehicleId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppointmentIntegrityTest {

    @Test
    void rejectsAppointmentWhenVehicleBelongsToAnotherCustomer() {
        UUID tenantId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        UUID requestingCustomerId = UUID.randomUUID();
        UUID actualOwnerCustomerId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();

        AppointmentRepositoryPort appointmentRepo = mock(AppointmentRepositoryPort.class);
        CustomerRepositoryPort customerRepo = mock(CustomerRepositoryPort.class);
        VehicleRepositoryPort vehicleRepo = mock(VehicleRepositoryPort.class);
        UnitOfWork uow = mock(UnitOfWork.class);
        when(uow.callInTransaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());

        when(customerRepo.findById(new CustomerId(requestingCustomerId), new TenantId(tenantId)))
                .thenReturn(Optional.of(mock(Customer.class)));
        Vehicle vehicle = new Vehicle(
                new VehicleId(vehicleId),
                new TenantId(tenantId),
                new CustomerId(actualOwnerCustomerId),
                new Plate("ABC-123"),
                "Toyota", "Corolla", 2022, null, null, null, Instant.now()
        );
        when(vehicleRepo.findById(new VehicleId(vehicleId), new TenantId(tenantId)))
                .thenReturn(Optional.of(vehicle));

        AppointmentApplicationService service = new AppointmentApplicationService(appointmentRepo, customerRepo, vehicleRepo, uow,
                mock(WorkshopAppointmentResources.class), mock(AppointmentNotificationPort.class));

        ScheduleAppointmentCommand cmd = new ScheduleAppointmentCommand(
                tenantId, branchId, requestingCustomerId, vehicleId,
                Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200), "Check"
        );
        assertThrows(IllegalArgumentException.class, () -> service.schedule(cmd));
    }

    @Test
    void rejectsAppointmentWhenBranchDoesNotBelongToWorkshop() {
        UUID tenantId = UUID.randomUUID();
        UUID foreignBranchId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();

        AppointmentRepositoryPort appointmentRepo = mock(AppointmentRepositoryPort.class);
        CustomerRepositoryPort customerRepo = mock(CustomerRepositoryPort.class);
        VehicleRepositoryPort vehicleRepo = mock(VehicleRepositoryPort.class);
        OperatingHoursCheckPort operatingHoursCheckPort = mock(OperatingHoursCheckPort.class);
        UnitOfWork uow = mock(UnitOfWork.class);
        when(uow.callInTransaction(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());

        when(customerRepo.findById(new CustomerId(customerId), new TenantId(tenantId)))
                .thenReturn(Optional.of(mock(Customer.class)));
        Vehicle vehicle = new Vehicle(
                new VehicleId(vehicleId),
                new TenantId(tenantId),
                new CustomerId(customerId),
                new Plate("XYZ-789"),
                "Honda", "Civic", 2023, null, null, null, Instant.now()
        );
        when(vehicleRepo.findById(new VehicleId(vehicleId), new TenantId(tenantId)))
                .thenReturn(Optional.of(vehicle));
        doThrow(new IllegalArgumentException("Branch does not belong to workshop"))
                .when(operatingHoursCheckPort).assertBranchBelongsToWorkshop(foreignBranchId, tenantId);

        AppointmentApplicationService service = new AppointmentApplicationService(appointmentRepo, customerRepo, vehicleRepo, uow,
                mock(WorkshopAppointmentResources.class), mock(AppointmentNotificationPort.class));
        service.setOperatingHoursCheckPort(operatingHoursCheckPort);

        ScheduleAppointmentCommand cmd = new ScheduleAppointmentCommand(
                tenantId, foreignBranchId, customerId, vehicleId,
                Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200), "Check"
        );
        assertThrows(IllegalArgumentException.class, () -> service.schedule(cmd));
    }
}
