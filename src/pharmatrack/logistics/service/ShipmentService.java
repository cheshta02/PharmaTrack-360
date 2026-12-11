package pharmatrack.logistics.service;

import pharmatrack.common.exception.ValidationException;
import pharmatrack.common.util.IdGenerator;
import pharmatrack.logistics.model.BatchAllocation;
import pharmatrack.logistics.model.Shipment;
import pharmatrack.logistics.model.ShipmentPriority;
import pharmatrack.logistics.model.ShipmentStatus;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.PharmaceuticalProduct;
import pharmatrack.temperature.model.TemperaturePolicy;
import pharmatrack.temperature.service.ProductBatchService;
import pharmatrack.temperature.service.ProductService;
import pharmatrack.temperature.service.TemperaturePolicyService;

import java.time.LocalDateTime;
import java.util.*;

public class ShipmentService {
    private final InMemoryDataStore dataStore;
    private final ShipmentValidator validator;
    private final ProductBatchService batchService;

    public static final Comparator<Shipment> PRIORITY_COMPARATOR = Comparator.comparing((Shipment s) -> s.getPriority().getRank())
        .thenComparing(Shipment::getRegistrationTime);

    public ShipmentService(InMemoryDataStore dataStore, ShipmentValidator validator, ProductBatchService batchService) {
        this.dataStore = dataStore;
        this.validator = validator;
        this.batchService = batchService;
    }

    public Shipment registerShipment(String shipmentId, String orderRef, String destinationCity, double destLat, double destLon, String productId, String batchId, int requiredQuantity, int requiredCrates, ShipmentPriority priority, LocalDateTime deadline) {
        if (shipmentId == null || shipmentId.trim().isEmpty()) {
             IdGenerator.setSequenceMinimum("SH",5);
            shipmentId = IdGenerator.nextId("SH");
        }
        if (dataStore.getShipments().containsKey(shipmentId)) {
            throw new ValidationException("Shipment with ID " + shipmentId + " already exists.");
        }

        validator.validateRegistration(orderRef, destinationCity, productId, batchId, requiredQuantity, requiredCrates, deadline);

        Shipment shipment = new Shipment(shipmentId, orderRef, destinationCity, destLat, destLon, productId, batchId, requiredQuantity, requiredCrates, priority, deadline);

        dataStore.getShipments().put(shipmentId, shipment);
        return shipment;
    }

    public Optional<Shipment> findShipmentById(String shipmentId) {
        if (shipmentId == null) return Optional.empty();
        return Optional.ofNullable(dataStore.getShipments().get(shipmentId));
    }

    public List<Shipment> getAllShipments() {
        return new ArrayList<>(dataStore.getShipments().values());
    }

    public List<Shipment> getPendingShipmentsSortedByPriority() {
        PriorityQueue<Shipment> queue = new PriorityQueue<>(PRIORITY_COMPARATOR);
        dataStore.getShipments().values().stream().filter(s -> s.getStatus() == ShipmentStatus.PENDING).forEach(queue::offer);

        List<Shipment> sortedList = new ArrayList<>();
        while (!queue.isEmpty()) {
            sortedList.add(queue.poll());
        }
        return sortedList;
    }
    public synchronized WarehouseSelectionService.WarehouseFeasibilityResult allocateShipmentWithFEFO(
            String shipmentId,
            WarehouseSelectionService warehouseSelectionService,
            CrateAllocationService crateAllocationService,
            ProductService productService,
            TemperaturePolicyService policyService) {
        Shipment shipment = findShipmentById(shipmentId)
                .orElseThrow(() -> new ValidationException("Shipment " + shipmentId + " not found."));
        if (shipment.getStatus() != ShipmentStatus.PENDING) {
            throw new ValidationException("Only PENDING shipments can be allocated. Current status: " + shipment.getStatus());
        }

        WarehouseSelectionService.WarehouseFeasibilityResult result = warehouseSelectionService.selectFeasibleWarehouse(
                shipment.getDestinationCity(),
                shipment.getProductId(),
                shipment.getRequiredQuantity(),
                shipment.getRequiredCrates(),
                shipment.getExpectedDeliveryDeadline());

        if (!result.isFeasible()) {
            return result;
        }

        String warehouseId = result.getSelectedWarehouse().getWarehouseId();
        List<BatchAllocation> reservedAllocations = Collections.emptyList();
        String prevWarehouse = shipment.getSourceWarehouseId();
        String prevBatch = shipment.getBatchId();
        List<BatchAllocation> prevAllocations = new ArrayList<>(shipment.getBatchAllocations());

        try {
            reservedAllocations = batchService.allocateStockFEFO(warehouseId, shipment.getProductId(), shipment.getRequiredQuantity());
            shipment.setSourceWarehouseId(warehouseId);
            shipment.setBatchAllocations(reservedAllocations);

            PharmaceuticalProduct prod = productService.findProductById(shipment.getProductId())
                    .orElseThrow(() -> new ValidationException("Product not found: " + shipment.getProductId()));
            TemperaturePolicy pol = policyService.findPolicyById(prod.getPolicyId())
                    .orElseThrow(() -> new ValidationException("Policy not found: " + prod.getPolicyId()));

            crateAllocationService.allocateCratesForShipment(shipment, pol);
            shipment.transitionStatus(ShipmentStatus.ALLOCATED);
            return result;
        } catch (RuntimeException ex) {
            crateAllocationService.releaseAllocatedCrates(shipment);
            batchService.releaseBatchAllocations(reservedAllocations);
            shipment.setSourceWarehouseId(prevWarehouse);
            shipment.setBatchAllocations(prevAllocations);
            if (prevAllocations.isEmpty()) {
                shipment.setBatchId(prevBatch);
            }
            throw ex;
        }
    }

    public void cancelShipment(String shipmentId) {
        Shipment shipment = findShipmentById(shipmentId)
                .orElseThrow(() -> new ValidationException("Shipment " + shipmentId + " not found."));

        if (shipment.getStatus() == ShipmentStatus.IN_TRANSIT || shipment.getStatus() == ShipmentStatus.DELIVERED) {
            throw new ValidationException("Cannot cancel shipment " + shipmentId + " because it is " + shipment.getStatus());
        }

        if (shipment.getStatus() == ShipmentStatus.ALLOCATED) {
            if (!shipment.getBatchAllocations().isEmpty()) {
                batchService.releaseBatchAllocations(shipment.getBatchAllocations());
            } else if (shipment.getBatchId() != null) {
                batchService.releaseBatchStock(shipment.getBatchId(), shipment.getRequiredQuantity());
            }
        }

        for (String crateId : shipment.getAllocatedCrateIds()) {
            var crate = dataStore.getCrates().get(crateId);
            if (crate != null) {
                crate.setCurrentShipmentId(null);
                crate.transitionStatus(pharmatrack.temperature.model.CrateStatus.AVAILABLE);
            }
        }
        shipment.setAllocatedCrates(new ArrayList<>());

        shipment.transitionStatus(ShipmentStatus.CANCELLED);
    }
}
