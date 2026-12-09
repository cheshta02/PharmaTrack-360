package pharmatrack.ui;

import pharmatrack.common.util.InputValidator;
import pharmatrack.integration.TemperatureShipmentBridge;
import pharmatrack.logistics.model.ShipmentEvent;
import pharmatrack.logistics.model.VehicleTrip;
import pharmatrack.logistics.model.Warehouse;
import pharmatrack.logistics.service.WarehouseInventoryService;
import pharmatrack.logistics.service.WarehouseService;
import pharmatrack.logistics.tracking.ShipmentTracker;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.SensorStatus;
import pharmatrack.temperature.service.ExpiryManagementService;
import pharmatrack.temperature.service.SensorHealthMonitor;
import pharmatrack.temperature.service.TemperatureStatistics;

import java.util.*;

public class ReportMenu {
    private final InMemoryDataStore dataStore;
    private final TemperatureStatistics temperatureStats;
    private final SensorHealthMonitor sensorHealthMonitor;
    private final WarehouseService warehouseService;
    private final WarehouseInventoryService inventoryService;
    private final ShipmentTracker shipmentTracker;
    private final TemperatureShipmentBridge bridge;
    private final ExpiryManagementService expiryService;

    public ReportMenu(InMemoryDataStore dataStore,
                      TemperatureStatistics temperatureStats,
                      SensorHealthMonitor sensorHealthMonitor,
                      WarehouseService warehouseService,
                      WarehouseInventoryService inventoryService,
                      ShipmentTracker shipmentTracker,
                      TemperatureShipmentBridge bridge) {
        this(dataStore, temperatureStats, sensorHealthMonitor, warehouseService, inventoryService,
                shipmentTracker, bridge, new ExpiryManagementService(dataStore));
    }

    public ReportMenu(InMemoryDataStore dataStore,
                      TemperatureStatistics temperatureStats,
                      SensorHealthMonitor sensorHealthMonitor,
                      WarehouseService warehouseService,
                      WarehouseInventoryService inventoryService,
                      ShipmentTracker shipmentTracker,
                      TemperatureShipmentBridge bridge,
                      ExpiryManagementService expiryService) {
        this.dataStore = dataStore;
        this.temperatureStats = temperatureStats;
        this.sensorHealthMonitor = sensorHealthMonitor;
        this.warehouseService = warehouseService;
        this.inventoryService = inventoryService;
        this.shipmentTracker = shipmentTracker;
        this.bridge = bridge;
        this.expiryService = expiryService != null ? expiryService : new ExpiryManagementService(dataStore);
    }

    public void display(Scanner scanner) {
        while (true) {
            System.out.println("\n========================================================");
            System.out.println("               ALERTS & REPORTS MENU                    ");
            System.out.println("========================================================");
            System.out.println(" 1. Crates Cold-Chain Status Report");
            System.out.println(" 2. Temperature Excursions History");
            System.out.println(" 3. Sensor Health Report");
            System.out.println(" 4. Warehouse Inventory Status (FEFO & Expiry Summary)");
            System.out.println(" 5. Active Vehicle Trips & Route Tracking");
            System.out.println(" 6. Integrated Shipment Cold-Chain Alerts");
            System.out.println(" 7. Complete System Audit Events Stream");
            System.out.println(" 8. Batch Expiry & Alerts Report");
            System.out.println(" 9. Sensor Fault History & Affected Shipments");
            System.out.println(" 0. Back to Main Menu");
            System.out.println("========================================================");

            int choice = InputValidator.readInt(scanner, "Select option", 0, 9);
            switch (choice) {
                case 1 -> System.out.println("\n" + temperatureStats.generateCratesCurrentTemperatureReport());
                case 2 -> System.out.println("\n" + temperatureStats.generateExcursionSummaryReport());
                case 3 -> System.out.println("\n" + sensorHealthMonitor.generateHealthReport());
                case 4 -> handleWarehouseReports();
                case 5 -> handleTripReports(scanner);
                case 6 -> System.out.println("\n" + bridge.generateAlertsSummary());
                case 7 -> handleAuditStream();
                case 8 -> handleExpiryReportViews(scanner);
                case 9 -> handleSensorFaultReports(scanner);
                case 0 -> { return; }
            }
        }
    }

    private void handleWarehouseReports() {
        for (Warehouse wh : warehouseService.getAllWarehouses()) {
            System.out.println("\n" + inventoryService.generateInventoryReport(wh.getWarehouseId()));
        }
    }

    private void handleTripReports(Scanner scanner) {
        List<VehicleTrip> trips = new java.util.ArrayList<>(dataStore.getVehicleTrips().values());
        if (trips.isEmpty()) {
            System.out.println("No trips currently registered.");
            return;
        }

        System.out.println("\nAvailable Trips: " + trips.stream().map(VehicleTrip::getTripId).toList());
        String tripId = InputValidator.readString(scanner, "Enter Trip ID to view tracking", false);
        System.out.println("\n" + shipmentTracker.generateTripTrackingReport(tripId));
    }

    private void handleAuditStream() {
        System.out.println("\n=== System Audit Events Log ===");
        List<ShipmentEvent> events = dataStore.getEvents();
        if (events.isEmpty()) {
            System.out.println("No events logged yet.");
            return;
        }
        for (ShipmentEvent evt : events) {
            System.out.println("  " + evt);
        }
    }

    private void handleExpiryReportViews(Scanner scanner) {
        System.out.println("\n--- Batch Expiry Report Views ---");
        System.out.println("1. Full Expiry Overview");
        System.out.println("2. Expired Batches");
        System.out.println("3. Expiring Within 7 Days");
        System.out.println("4. Expiring Within 15 Days");
        System.out.println("5. Expiring Within 30 Days");
        System.out.println("6. All Valid Batches");
        int opt = InputValidator.readInt(scanner, "Select view", 1, 6);
        switch (opt) {
            case 1 -> System.out.println("\n" + expiryService.generateFullExpirySummaryReport());
            case 2 -> System.out.println("\n" + expiryService.generateExpiryReport("Expired Batches", expiryService.getExpiredBatches()));
            case 3 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 7 Days", expiryService.getBatchesExpiringWithinDays(7)));
            case 4 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 15 Days", expiryService.getBatchesExpiringWithinDays(15)));
            case 5 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 30 Days", expiryService.getBatchesExpiringWithinDays(30)));
            case 6 -> System.out.println("\n" + expiryService.generateExpiryReport("All Valid Batches", expiryService.getValidBatches()));
        }
    }

    private void handleSensorFaultReports(Scanner scanner) {
        System.out.println("\n--- Sensor Faults & Affected Shipments ---");
        System.out.println("1. Inactive Sensors");
        System.out.println("2. Faulty Sensors");
        System.out.println("3. Sensor Fault History");
        System.out.println("4. Affected Crates & Shipments");
        int opt = InputValidator.readInt(scanner, "Select view", 1, 4);
        switch (opt) {
            case 1 -> System.out.println("\n" + sensorHealthMonitor.generateStatusFilteredReport(SensorStatus.INACTIVE));
            case 2 -> System.out.println("\n" + sensorHealthMonitor.generateStatusFilteredReport(SensorStatus.FAULTY));
            case 3 -> System.out.println("\n" + sensorHealthMonitor.generateSensorFaultHistoryReport());
            case 4 -> System.out.println("\n" + sensorHealthMonitor.generateAffectedCratesAndShipmentsReport());
        }
    }
}
