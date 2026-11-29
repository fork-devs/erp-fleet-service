package com.erp.fleet.application.service;

import com.erp.fleet.application.dto.command.RegisterVehicleCommand;
import com.erp.fleet.application.dto.command.UpdateVehicleCommand;
import com.erp.fleet.application.dto.result.VehicleResult;
import com.erp.fleet.application.usecase.DeactivateVehicleUseCase;
import com.erp.fleet.application.usecase.GetVehicleUseCase;
import com.erp.fleet.application.usecase.RegisterVehicleUseCase;
import com.erp.fleet.application.usecase.UpdateVehicleUseCase;
import com.erp.fleet.domain.exception.CustomerNotFoundException;
import com.erp.fleet.domain.exception.PlateAlreadyExistsException;
import com.erp.fleet.domain.exception.VehicleNotFoundException;
import com.erp.fleet.domain.model.Customer;
import com.erp.fleet.domain.model.Vehicle;
import com.erp.fleet.domain.port.CustomerRepositoryPort;
import com.erp.fleet.domain.port.UnitOfWork;
import com.erp.fleet.domain.port.VehicleRepositoryPort;
import com.erp.fleet.domain.valueobject.CustomerId;
import com.erp.fleet.domain.valueobject.Plate;
import com.erp.fleet.domain.valueobject.TenantId;
import com.erp.fleet.domain.valueobject.VehicleId;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VehicleManagementService implements
        RegisterVehicleUseCase, GetVehicleUseCase, UpdateVehicleUseCase, DeactivateVehicleUseCase {

    private final VehicleRepositoryPort vehicleRepository;
    private final CustomerRepositoryPort customerRepository;
    private final UnitOfWork unitOfWork;

    public VehicleManagementService(VehicleRepositoryPort vehicleRepository,
                                    CustomerRepositoryPort customerRepository,
                                    UnitOfWork unitOfWork) {
        this.vehicleRepository = vehicleRepository;
        this.customerRepository = customerRepository;
        this.unitOfWork = unitOfWork;
    }

    @Override
    public VehicleResult register(RegisterVehicleCommand cmd) {
        return unitOfWork.callInTransaction(() -> {
            TenantId tenantId = new TenantId(cmd.tenantId());
            Plate plate = Plate.of(cmd.plate());
            if (vehicleRepository.existsByPlate(plate.getValue(), tenantId)) {
                throw new PlateAlreadyExistsException(plate.getValue());
            }
            CustomerId customerId = new CustomerId(cmd.customerId());
            // El vehiculo pertenece a un cliente DEL TALLER: sin esta
            // comprobacion se podrian colgar vehiculos de un cliente de otro.
            Customer owner = customerRepository.findById(customerId, tenantId)
                    .orElseThrow(() -> new CustomerNotFoundException(cmd.customerId().toString()));
            Vehicle vehicle = Vehicle.create(tenantId, customerId,
                    plate, cmd.brand(), cmd.model(), cmd.year(), cmd.vin());
            return toResult(vehicleRepository.save(vehicle), owner);
        });
    }

    @Override
    public VehicleResult getById(UUID vehicleId, UUID tenantId) {
        return unitOfWork.callInTransaction(() -> {
            TenantId tId = new TenantId(tenantId);
            Vehicle vehicle = vehicleRepository.findById(new VehicleId(vehicleId), tId)
                    .orElseThrow(() -> new VehicleNotFoundException(vehicleId.toString()));
            Customer owner = customerRepository.findById(vehicle.getCustomerId(), tId).orElse(null);
            return toResult(vehicle, owner);
        });
    }

    @Override
    public List<VehicleResult> listAll(UUID tenantId) {
        return unitOfWork.callInTransaction(() -> {
            TenantId tId = new TenantId(tenantId);
            return toResultsWithOwners(vehicleRepository.findAllByTenantId(tId), tId);
        });
    }

    @Override
    public List<VehicleResult> listByCustomer(UUID customerId, UUID tenantId) {
        return unitOfWork.callInTransaction(() -> {
            TenantId tId = new TenantId(tenantId);
            return toResultsWithOwners(vehicleRepository.findByCustomerId(new CustomerId(customerId), tId), tId);
        });
    }

    @Override
    public VehicleResult update(UpdateVehicleCommand cmd) {
        return unitOfWork.callInTransaction(() -> {
            TenantId tenantId = new TenantId(cmd.tenantId());
            Vehicle vehicle = vehicleRepository.findById(new VehicleId(cmd.vehicleId()), tenantId)
                    .orElseThrow(() -> new VehicleNotFoundException(cmd.vehicleId().toString()));
            vehicle.update(cmd.brand(), cmd.model(), cmd.year(), cmd.vin());
            Vehicle saved = vehicleRepository.save(vehicle);
            Customer owner = customerRepository.findById(saved.getCustomerId(), tenantId).orElse(null);
            return toResult(saved, owner);
        });
    }

    @Override
    public void deactivate(UUID vehicleId, UUID tenantId) {
        unitOfWork.runInTransaction(() -> {
            Vehicle vehicle = vehicleRepository.findById(new VehicleId(vehicleId), new TenantId(tenantId))
                    .orElseThrow(() -> new VehicleNotFoundException(vehicleId.toString()));
            vehicle.deactivate();
            vehicleRepository.save(vehicle);
        });
    }

    private List<VehicleResult> toResultsWithOwners(List<Vehicle> vehicles, TenantId tenantId) {
        if (vehicles.isEmpty()) {
            return List.of();
        }
        List<CustomerId> customerIds = vehicles.stream()
                .map(Vehicle::getCustomerId)
                .distinct()
                .collect(Collectors.toList());
        Map<UUID, Customer> ownersById = customerRepository.findAllByIds(customerIds, tenantId).stream()
                .collect(Collectors.toMap(c -> c.getId().getValue(), Function.identity(), (a, b) -> a));
        return vehicles.stream()
                .map(v -> toResult(v, ownersById.get(v.getCustomerId().getValue())))
                .collect(Collectors.toList());
    }

    private VehicleResult toResult(Vehicle v, Customer owner) {
        return new VehicleResult(
                v.getId().getValue(), v.getTenantId().getValue(), v.getCustomerId().getValue(),
                v.getPlate().getValue(), v.getBrand(), v.getModel(), v.getYear(), v.getVin(),
                v.getValidationStatus().name(), v.getStatus().name(), v.getCreatedAt(),
                owner != null ? owner.getFullName() : null,
                owner != null ? owner.getPhone() : null
        );
    }
}
