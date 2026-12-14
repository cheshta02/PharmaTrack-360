package pharmatrack.db;

import pharmatrack.common.util.IdGenerator;
import pharmatrack.db.dao.*;
import pharmatrack.logistics.model.*;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class DatabaseStorageService {
    private static final Pattern ID_NUM_PATTERN = Pattern.compile("^([A-Za-z]+)(\\d+)$");

    private final DatabaseConnectionManager connectionManager;
    private final TemperaturePolicyDao policyDao = new TemperaturePolicyDao();
    private final ProductDao productDao = new ProductDao();
    private final WarehouseDao warehouseDao = new WarehouseDao();
    private final ProductBatchDao batchDao = new ProductBatchDao();
    private final VehicleDao vehicleDao = new VehicleDao();
    private final CrateDao crateDao = new CrateDao();
    private final SensorDao sensorDao = new SensorDao();
    private final ShipmentDao shipmentDao = new ShipmentDao();
    private final VehicleTripDao tripDao = new VehicleTripDao();
    private final TelemetryDao telemetryDao = new TelemetryDao();

    private boolean dbActive = false;

    public DatabaseStorageService(DatabaseConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public DatabaseConnectionManager getConnectionManager() {
        return connectionManager;
    }

    public boolean isDbActive() {
        return dbActive;
    }

    public void setDbActive(boolean dbActive) {
        this.dbActive = dbActive;
    }

    public boolean testAndActivate() {
        boolean ok = connectionManager.testConnection();
        this.dbActive = ok;
        return ok;
    }

    public boolean isDatabasePopulated() throws SQLException {
        try (Connection conn = connectionManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM warehouses");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getInt(1) > 0;
        }
    }

    public void loadAll(InMemoryDataStore store) throws SQLException {
        try (Connection conn = connectionManager.getConnection()) {
            store.clear();

            for (TemperaturePolicy p : policyDao.findAll(conn)) {
                store.getPolicies().put(p.getPolicyId(), p);
            }
            for (PharmaceuticalProduct p : productDao.findAll(conn)) {
                store.getProducts().put(p.getProductId(), p);
            }
            for (Warehouse w : warehouseDao.findAll(conn)) {
                store.getWarehouses().put(w.getWarehouseId(), w);
                store.getWarehouseInventories().computeIfAbsent(w.getWarehouseId(), WarehouseInventory::new);
                store.getGeocodingCache().put(w.getCity().toLowerCase(), new double[]{w.getLatitude(), w.getLongitude()});
            }
            for (ProductBatch b : batchDao.findAll(conn)) {
                store.getBatches().put(b.getBatchId(), b);
                if (b.getWarehouseId() != null) {
                    store.getWarehouseInventories()
                            .computeIfAbsent(b.getWarehouseId(), WarehouseInventory::new)
                            .addBatch(b.getBatchId());
                }
            }
            for (Vehicle v : vehicleDao.findAll(conn)) {
                store.getVehicles().put(v.getVehicleId(), v);
                if (v.getHomeWarehouseId() != null) {
                    store.getWarehouseInventories()
                            .computeIfAbsent(v.getHomeWarehouseId(), WarehouseInventory::new)
                            .addVehicle(v.getVehicleId());
                }
            }
            List<Shipment> shipments = shipmentDao.findAll(conn);
            for (Shipment s : shipments) {
                store.getShipments().put(s.getShipmentId(), s);
                if (s.getStatus() == ShipmentStatus.PENDING && s.getSourceWarehouseId() != null) {
                    store.getWarehouseInventories()
                            .computeIfAbsent(s.getSourceWarehouseId(), WarehouseInventory::new)
                            .addPendingShipment(s.getShipmentId());
                }
            }
            for (VehicleTrip t : tripDao.findAll(conn, shipments)) {
                store.getVehicleTrips().put(t.getTripId(), t);
                if ((t.getStatus() == TripStatus.PLANNED
                        || t.getStatus() == TripStatus.DISPATCHED
                        || t.getStatus() == TripStatus.IN_TRANSIT)
                        && t.getSourceWarehouseId() != null) {
                    store.getWarehouseInventories()
                            .computeIfAbsent(t.getSourceWarehouseId(), WarehouseInventory::new)
                            .addActiveTrip(t.getTripId());
                }
            }
            for (Crate c : crateDao.findAll(conn)) {
                store.getCrates().put(c.getCrateId(), c);
                if (c.getWarehouseId() != null) {
                    store.getWarehouseInventories()
                            .computeIfAbsent(c.getWarehouseId(), WarehouseInventory::new)
                            .addCrate(c.getCrateId());
                }
            }
            for (Sensor s : sensorDao.findAll(conn)) {
                store.getSensors().put(s.getSensorId(), s);
            }
            store.getReadings().addAll(telemetryDao.findAllReadings(conn));
            store.getExcursions().addAll(telemetryDao.findAllExcursions(conn));
            store.getSensorFaultEvents().addAll(telemetryDao.findAllSensorFaults(conn));
            store.getEvents().addAll(telemetryDao.findAllShipmentEvents(conn));

            syncIdGenerators(store);
        }
    }

    public void saveAll(InMemoryDataStore store) throws SQLException {
        connectionManager.executeInTransaction(conn -> {
            for (TemperaturePolicy p : store.getPolicies().values()) {
                policyDao.upsert(conn, p);
            }
            for (PharmaceuticalProduct p : store.getProducts().values()) {
                productDao.upsert(conn, p);
            }
            for (Warehouse w : store.getWarehouses().values()) {
                warehouseDao.upsert(conn, w);
            }
            for (ProductBatch b : store.getBatches().values()) {
                batchDao.upsert(conn, b);
            }
            for (Vehicle v : store.getVehicles().values()) {
                vehicleDao.upsert(conn, v);
            }
            for (VehicleTrip t : store.getVehicleTrips().values()) {
                tripDao.upsertTripHeader(conn, t);
            }
            for (Shipment s : store.getShipments().values()) {
                shipmentDao.upsertHeader(conn, s);
            }
            for (VehicleTrip t : store.getVehicleTrips().values()) {
                tripDao.upsertRouteAndCheckpoints(conn, t);
            }
            for (Crate c : store.getCrates().values()) {
                crateDao.upsert(conn, c);
            }
            for (Shipment s : store.getShipments().values()) {
                shipmentDao.syncBatchAllocations(conn, s);
                shipmentDao.syncAllocatedCrates(conn, s);
            }
            for (Sensor s : store.getSensors().values()) {
                sensorDao.upsert(conn, s);
            }
            for (TemperatureReading r : store.getReadings()) {
                telemetryDao.upsertReading(conn, r);
            }
            for (TemperatureExcursion e : store.getExcursions()) {
                telemetryDao.upsertExcursion(conn, e);
            }
            for (SensorFaultEvent f : store.getSensorFaultEvents()) {
                telemetryDao.upsertSensorFault(conn, f);
            }
            for (ShipmentEvent evt : store.getEvents()) {
                telemetryDao.upsertShipmentEvent(conn, evt);
            }
        });
    }

    public void savePolicy(TemperaturePolicy policy) {
        if (!dbActive || policy == null) return;
        runQuietTransaction(conn -> policyDao.upsert(conn, policy));
    }

    public void saveProduct(PharmaceuticalProduct product) {
        if (!dbActive || product == null) return;
        runQuietTransaction(conn -> productDao.upsert(conn, product));
    }

    public void saveBatch(ProductBatch batch) {
        if (!dbActive || batch == null) return;
        runQuietTransaction(conn -> batchDao.upsert(conn, batch));
    }

    public void saveShipment(Shipment shipment) {
        if (!dbActive || shipment == null) return;
        runQuietTransaction(conn -> {
            shipmentDao.upsertHeader(conn, shipment);
            shipmentDao.syncBatchAllocations(conn, shipment);
            shipmentDao.syncAllocatedCrates(conn, shipment);
        });
    }

    /**
     * Persists a complete FEFO shipment allocation (batches, crates, optional vehicle, and shipment)
     * in a single ACID MySQL transaction.
     */
    public void saveShipmentAllocationTransaction(Shipment shipment, Collection<ProductBatch> modifiedBatches, Collection<Crate> modifiedCrates, Vehicle vehicle) throws SQLException {
        if (!dbActive) return;
        connectionManager.executeInTransaction(conn -> {
            for (ProductBatch b : modifiedBatches) {
                batchDao.upsert(conn, b);
            }
            if (vehicle != null) {
                vehicleDao.upsert(conn, vehicle);
            }
            shipmentDao.upsertHeader(conn, shipment);
            for (Crate c : modifiedCrates) {
                crateDao.upsert(conn, c);
            }
            shipmentDao.syncBatchAllocations(conn, shipment);
            shipmentDao.syncAllocatedCrates(conn, shipment);
        });
    }

    public void saveTripTransaction(VehicleTrip trip, Collection<Shipment> shipments, Collection<Crate> crates, Vehicle vehicle) {
        if (!dbActive || trip == null) return;
        runQuietTransaction(conn -> {
            if (vehicle != null) {
                vehicleDao.upsert(conn, vehicle);
            }
            tripDao.upsertTripHeader(conn, trip);
            for (Shipment s : shipments) {
                shipmentDao.upsertHeader(conn, s);
            }
            tripDao.upsertRouteAndCheckpoints(conn, trip);
            for (Crate c : crates) {
                crateDao.upsert(conn, c);
            }
        });
    }

    public void saveDeliveryTransaction(Shipment shipment, Collection<ProductBatch> modifiedBatches, Collection<Crate> modifiedCrates, VehicleTrip trip, Vehicle vehicle) {
        if (!dbActive) return;
        runQuietTransaction(conn -> {
            for (ProductBatch b : modifiedBatches) {
                batchDao.upsert(conn, b);
            }
            if (vehicle != null) {
                vehicleDao.upsert(conn, vehicle);
            }
            if (trip != null) {
                tripDao.upsertTripHeader(conn, trip);
                tripDao.upsertRouteAndCheckpoints(conn, trip);
            }
            if (shipment != null) {
                shipmentDao.upsertHeader(conn, shipment);
            }
            for (Crate c : modifiedCrates) {
                crateDao.upsert(conn, c);
            }
        });
    }

    public void saveCrate(Crate crate) {
        if (!dbActive || crate == null) return;
        runQuietTransaction(conn -> crateDao.upsert(conn, crate));
    }

    public void saveSensor(Sensor sensor) {
        if (!dbActive || sensor == null) return;
        runQuietTransaction(conn -> sensorDao.upsert(conn, sensor));
    }

    public void saveVehicle(Vehicle vehicle) {
        if (!dbActive || vehicle == null) return;
        runQuietTransaction(conn -> vehicleDao.upsert(conn, vehicle));
    }

    public void saveReading(TemperatureReading reading) {
        if (!dbActive || reading == null) return;
        runQuietTransaction(conn -> telemetryDao.upsertReading(conn, reading));
    }

    public void saveExcursion(TemperatureExcursion excursion) {
        if (!dbActive || excursion == null) return;
        runQuietTransaction(conn -> telemetryDao.upsertExcursion(conn, excursion));
    }

    public void saveSensorFault(SensorFaultEvent fault) {
        if (!dbActive || fault == null) return;
        runQuietTransaction(conn -> telemetryDao.upsertSensorFault(conn, fault));
    }

    public void saveEvent(ShipmentEvent event) {
        if (!dbActive || event == null) return;
        runQuietTransaction(conn -> telemetryDao.upsertShipmentEvent(conn, event));
    }

    private void runQuietTransaction(DatabaseConnectionManager.VoidTransactionWork work) {
        try {
            connectionManager.executeInTransaction(work);
        } catch (SQLException e) {
            System.err.println("[DB Warning] Could not persist change to MySQL: " + e.getMessage());
        }
    }

    public static void syncIdGenerators(InMemoryDataStore store) {
        updateMinForIds(store.getPolicies().keySet());
        updateMinForIds(store.getProducts().keySet());
        updateMinForIds(store.getWarehouses().keySet());
        updateMinForIds(store.getBatches().keySet());
        updateMinForIds(store.getVehicles().keySet());
        updateMinForIds(store.getCrates().keySet());
        updateMinForIds(store.getSensors().keySet());
        updateMinForIds(store.getShipments().keySet());
        updateMinForIds(store.getVehicleTrips().keySet());

        for (VehicleTrip t : store.getVehicleTrips().values()) {
            if (t.getRoute() != null) {
                updateMinForId(t.getRoute().getRouteId());
                for (RouteCheckpoint cp : t.getRoute().getCheckpoints()) {
                    updateMinForId(cp.getCheckpointId());
                }
            }
        }
        for (TemperatureReading r : store.getReadings()) updateMinForId(r.getReadingId());
        for (TemperatureExcursion e : store.getExcursions()) updateMinForId(e.getExcursionId());
        for (SensorFaultEvent f : store.getSensorFaultEvents()) updateMinForId(f.getFaultId());
        for (ShipmentEvent evt : store.getEvents()) updateMinForId(evt.getEventId());
    }

    private static void updateMinForIds(Collection<String> ids) {
        for (String id : ids) {
            updateMinForId(id);
        }
    }

    private static void updateMinForId(String id) {
        if (id == null) return;
        Matcher m = ID_NUM_PATTERN.matcher(id.trim());
        if (m.matches()) {
            try {
                String prefix = m.group(1);
                int num = Integer.parseInt(m.group(2));
                IdGenerator.setSequenceMinimum(prefix, num);
            } catch (NumberFormatException ignored) {
            }
        }
    }
}
