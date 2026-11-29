package com.erp.fleet.infrastructure.persistence.adapter;

import com.erp.fleet.domain.model.Appointment;
import com.erp.fleet.domain.model.AppointmentResources;
import com.erp.fleet.domain.model.AppointmentStatus;
import com.erp.fleet.domain.port.AppointmentRepositoryPort;
import com.erp.fleet.domain.valueobject.*;
import com.erp.fleet.infrastructure.persistence.mapper.AppointmentPersistenceMapper;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataAppointmentRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class AppointmentPersistenceAdapter implements AppointmentRepositoryPort {

    private final SpringDataAppointmentRepository repo;

    public AppointmentPersistenceAdapter(SpringDataAppointmentRepository repo) {
        this.repo = repo;
    }

    @Override
    public void lockSchedule(TenantId tenantId, String key) {
        repo.lockSchedule(tenantId.getValue() + ":" + key);
    }

    @Override
    public Appointment save(Appointment appointment) {
        var entity = AppointmentPersistenceMapper.toEntity(appointment);
        var saved = repo.save(entity);
        return AppointmentPersistenceMapper.toDomain(saved);
    }

    @Override
    public Optional<Appointment> findById(AppointmentId id, TenantId tenantId) {
        return repo.findByIdAndTenantId(id.getValue(), tenantId.getValue())
                .map(AppointmentPersistenceMapper::toDomain);
    }

    @Override
    public List<Appointment> findWithFilters(TenantId tenantId, BranchId branchId,
                                            CustomerId customerId, VehicleId vehicleId,
                                            AppointmentStatus status) {
        UUID branchUid = branchId != null ? branchId.getValue() : null;
        UUID customerUid = customerId != null ? customerId.getValue() : null;
        UUID vehicleUid = vehicleId != null ? vehicleId.getValue() : null;
        String statusStr = status != null ? status.name() : null;

        return repo.findByTenantIdOrderByScheduledStartAsc(tenantId.getValue()).stream()
                .filter(a -> branchUid == null || branchUid.equals(a.getBranchId()))
                .filter(a -> customerUid == null || customerUid.equals(a.getCustomerId()))
                .filter(a -> vehicleUid == null || vehicleUid.equals(a.getVehicleId()))
                .filter(a -> statusStr == null || statusStr.equals(a.getStatus()))
                .map(AppointmentPersistenceMapper::toDomain)
                .toList();
    }

    @Override
    public boolean hasOverlappingResources(TenantId tenantId, BranchId branchId, AppointmentResources resources,
                                           Instant start, Instant end, AppointmentId excludeId) {
        return repo.hasOverlappingResources(tenantId.getValue(), branchId.getValue(), resources.bayNumber(),
                resources.technicianId(), start, end, excludeId != null ? excludeId.getValue() : null);
    }

    @Override
    public boolean hasOverlappingAppointment(TenantId tenantId, VehicleId vehicleId,
                                            Instant start, Instant end, AppointmentId excludeId) {
        UUID excludeUid = excludeId != null ? excludeId.getValue() : null;
        return repo.hasOverlappingAppointment(tenantId.getValue(), vehicleId.getValue(), start, end, excludeUid);
    }
}
