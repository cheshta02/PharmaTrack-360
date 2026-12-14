package pharmatrack;

import pharmatrack.db.DatabaseConfig;
import pharmatrack.db.DatabaseConnectionManager;
import pharmatrack.db.DatabaseStorageService;
import pharmatrack.integration.TemperatureShipmentBridge;
import pharmatrack.logistics.routing.*;
import pharmatrack.logistics.service.*;
import pharmatrack.logistics.tracking.RouteSimulator;
import pharmatrack.logistics.tracking.ShipmentDelayDetector;
import pharmatrack.logistics.tracking.ShipmentTracker;
import pharmatrack.storage.DataBootstrapper;
import pharmatrack.storage.FileStorageService;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.service.*;
import pharmatrack.temperature.simulator.SensorSimulator;
import pharmatrack.ui.LogisticsMenu;
import pharmatrack.ui.MainMenu;
import pharmatrack.ui.ReportMenu;
import pharmatrack.ui.TemperatureMenu;

import java.io.File;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) {

        InMemoryDataStore dataStore = new InMemoryDataStore();
        FileStorageService fileStorageService = new FileStorageService("data");

        TemperaturePolicyService policyService = new TemperaturePolicyService(dataStore);
        ProductService productService = new ProductService(dataStore, policyService);
        ExpiryManagementService expiryService = new ExpiryManagementService(dataStore);
        ProductBatchService batchService = new ProductBatchService(dataStore, productService, expiryService);
        CrateService crateService = new CrateService(dataStore);
        CrateInventoryService crateInventoryService = new CrateInventoryService(dataStore, crateService);
        SensorService sensorService = new SensorService(dataStore, crateService);
        SensorHealthMonitor sensorHealthMonitor = new SensorHealthMonitor(dataStore);
        ExcursionDetector excursionDetector = new ExcursionDetector(dataStore);
        TemperatureMonitor temperatureMonitor = new TemperatureMonitor(
                dataStore, crateService, sensorService, batchService, productService,
                policyService, excursionDetector, sensorHealthMonitor);
        TemperatureStatistics temperatureStats = new TemperatureStatistics(dataStore, temperatureMonitor);
        SensorSimulator sensorSimulator = new SensorSimulator(
                dataStore, temperatureMonitor, sensorHealthMonitor, productService, policyService);

        WarehouseService warehouseService = new WarehouseService(dataStore);
        WarehouseInventoryService warehouseInventoryService = new WarehouseInventoryService(dataStore, expiryService);
        VehicleService vehicleService = new VehicleService(dataStore);
        VehicleCompatibilityValidator vehicleValidator = new VehicleCompatibilityValidator();
        ShipmentValidator shipmentValidator = new ShipmentValidator(dataStore);
        ShipmentService shipmentService = new ShipmentService(dataStore, shipmentValidator, batchService);

        GeocodingService geocodingService = new GeocodingService(dataStore);
        RoutingApiClient routingApiClient = new RoutingApiClient();
        RouteResponseParser routeResponseParser = new RouteResponseParser();
        CheckpointGenerator checkpointGenerator = new CheckpointGenerator(30.0, 60.0);
        RouteService routeService = new RouteService(geocodingService, routingApiClient, routeResponseParser, checkpointGenerator);

        WarehouseSelectionService warehouseSelectionService = new WarehouseSelectionService(
                dataStore, warehouseService, warehouseInventoryService, productService, batchService,
                policyService, crateInventoryService, vehicleService, vehicleValidator, geocodingService, expiryService);

        CrateAllocationService crateAllocationService = new CrateAllocationService(dataStore, crateService, crateInventoryService);
        VehicleAllocationService vehicleAllocationService = new VehicleAllocationService(vehicleService, vehicleValidator);
        EmergencyDispatchService emergencyDispatchService = new EmergencyDispatchService(
                dataStore, warehouseSelectionService, productService, policyService, batchService, crateAllocationService, vehicleAllocationService);
        ShipmentConsolidationService consolidationService = new ShipmentConsolidationService(vehicleValidator, crateService);
        TripService tripService = new TripService(dataStore, crateService, vehicleService, routeService, shipmentValidator);
        DeliveryService deliveryService = new DeliveryService(dataStore, crateService, batchService, vehicleService);
        CrateReturnService crateReturnService = new CrateReturnService(dataStore, crateService, vehicleService);
        ShipmentDelayDetector delayDetector = new ShipmentDelayDetector(dataStore, 15);
        RouteSimulator routeSimulator = new RouteSimulator(dataStore, deliveryService, crateReturnService, delayDetector, vehicleService);
        ShipmentTracker shipmentTracker = new ShipmentTracker(dataStore);

        TemperatureShipmentBridge bridge = new TemperatureShipmentBridge(dataStore, temperatureMonitor);

        DataBootstrapper bootstrapper = new DataBootstrapper(dataStore, warehouseService, vehicleService, policyService,
        productService, batchService, crateService, sensorService);

        // Initialize MySQL JDBC storage as primary persistent store
        DatabaseConfig dbConfig = DatabaseConfig.load();
        DatabaseConnectionManager dbConnManager = new DatabaseConnectionManager(dbConfig);
        DatabaseStorageService dbStorage = new DatabaseStorageService(dbConnManager);

        initializePersistence(dataStore, fileStorageService, bootstrapper, dbStorage, bridge, expiryService);

        // Wire live persistence hooks so expiry alerts and sensor faults write through to MySQL
        expiryService.setEventPersistenceHook(dbStorage::saveEvent);
        sensorHealthMonitor.setPersistenceHooks(
                dbStorage::saveSensorFault,
                dbStorage::saveEvent,
                dbStorage::saveShipment,
                dbStorage::saveSensor
        );

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sensorSimulator.shutdown();
            if (dbStorage.isDbActive()) {
                try {
                    dbStorage.saveAll(dataStore);
                } catch (Exception ignored) {
                }
            }
        }, "PharmaTrack-ShutdownHook"));

        TemperatureMenu temperatureMenu = new TemperatureMenu(
                dataStore, productService, policyService, batchService, crateService,
                sensorService, sensorSimulator, temperatureStats, expiryService, sensorHealthMonitor, dbStorage);
        LogisticsMenu logisticsMenu = new LogisticsMenu(
                dataStore, warehouseService, warehouseInventoryService, vehicleService, shipmentService,
                warehouseSelectionService, crateAllocationService, vehicleAllocationService, emergencyDispatchService,
                consolidationService, tripService, routeSimulator, shipmentTracker, crateReturnService,
                productService, policyService, batchService, dbStorage);
        ReportMenu reportMenu = new ReportMenu(
                dataStore, temperatureStats, sensorHealthMonitor, warehouseService,
                warehouseInventoryService, shipmentTracker, bridge, expiryService);

        MainMenu mainMenu = new MainMenu(
                dataStore, temperatureMenu, logisticsMenu, reportMenu, fileStorageService,
                warehouseService, warehouseInventoryService, vehicleService, dbStorage, bridge, expiryService);

        try (Scanner scanner = new Scanner(System.in)) {
            mainMenu.run(scanner);
        }
    }

    private static void initializePersistence(
            InMemoryDataStore dataStore,
            FileStorageService fileStorageService,
            DataBootstrapper bootstrapper,
            DatabaseStorageService dbStorage,
            TemperatureShipmentBridge bridge,
            ExpiryManagementService expiryService) {

        File warehouseFile = new File("data/warehouses.json");

        if (dbStorage.testAndActivate()) {
            try {
                if (dbStorage.isDatabasePopulated()) {
                    dbStorage.loadAll(dataStore);
                    System.out.println("[DB] Loaded existing data from MySQL database.");
                } else {
                    if (warehouseFile.exists() && warehouseFile.length() > 0) {
                        fileStorageService.loadAll(dataStore);
                        System.out.println("[DB] MySQL tables empty; migrating existing JSON data into MySQL...");
                    } else {
                        bootstrapper.bootstrapInitialData();
                        System.out.println("[DB] MySQL tables empty; bootstrapping initial PharmaTrack 360 dataset...");
                    }
                    dbStorage.saveAll(dataStore);
                    DatabaseStorageService.syncIdGenerators(dataStore);
                    System.out.println("[DB] Initial dataset persisted to MySQL successfully.");
                }
                bridge.rebuildFromStore();
                expiryService.syncAlertHistoryFromEvents();
                return;
            } catch (Exception e) {
                System.err.println("[DB Warning] MySQL connected, but initialization/load failed: " + e.getMessage());
                System.err.println("[DB Warning] Make sure you executed sql/schema.sql in MySQL Workbench. Falling back to JSON/bootstrap.");
                dbStorage.setDbActive(false);
            }
        } else {
            System.out.println("[DB Info] MySQL connection not active (configure config/db.properties and include mysql-connector-j on classpath).");
            System.out.println("[DB Info] Running with local JSON/in-memory fallback.");
        }

        if (warehouseFile.exists() && warehouseFile.length() > 0) {
            try {
                fileStorageService.loadAll(dataStore);
                DatabaseStorageService.syncIdGenerators(dataStore);
                bridge.rebuildFromStore();
                expiryService.syncAlertHistoryFromEvents();
            } catch (Exception e) {
                bootstrapper.bootstrapInitialData();
            }
        } else {
            bootstrapper.bootstrapInitialData();
            try {
                fileStorageService.saveAll(dataStore);
            } catch (Exception ignored) {
            }
        }
    }
}
