CREATE DATABASE IF NOT EXISTS pharmatrack360
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE pharmatrack360;

-- 1. Temperature Policies
CREATE TABLE IF NOT EXISTS temperature_policies (
    policy_id       VARCHAR(32)  PRIMARY KEY,
    name            VARCHAR(150) NOT NULL,
    min_temp        DOUBLE       NOT NULL,
    max_temp        DOUBLE       NOT NULL,
    unit            VARCHAR(16)  NOT NULL DEFAULT '°C',
    version         VARCHAR(32)  NOT NULL DEFAULT '1.0',
    effective_date  DATE         NOT NULL,
    description     TEXT         NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT chk_policy_temp_range CHECK (min_temp < max_temp)
) ENGINE=InnoDB;

-- 2. Pharmaceutical Products
CREATE TABLE IF NOT EXISTS pharmaceutical_products (
    product_id      VARCHAR(32)  PRIMARY KEY,
    name            VARCHAR(150) NOT NULL,
    category        VARCHAR(80)  NOT NULL,
    description     TEXT         NULL,
    policy_id       VARCHAR(32)  NOT NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    INDEX idx_product_policy (policy_id),
    CONSTRAINT fk_product_policy
        FOREIGN KEY (policy_id) REFERENCES temperature_policies(policy_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 3. Warehouses
CREATE TABLE IF NOT EXISTS warehouses (
    warehouse_id    VARCHAR(32)  PRIMARY KEY,
    name            VARCHAR(150) NOT NULL,
    city            VARCHAR(100) NOT NULL,
    latitude        DOUBLE       NOT NULL,
    longitude       DOUBLE       NOT NULL,
    INDEX idx_warehouse_city (city)
) ENGINE=InnoDB;

-- 4. Product Batches (available_quantity and expired status are derived, not duplicated)
CREATE TABLE IF NOT EXISTS product_batches (
    batch_id          VARCHAR(32) PRIMARY KEY,
    product_id        VARCHAR(32) NOT NULL,
    warehouse_id      VARCHAR(32) NOT NULL,
    mfg_date          DATE        NOT NULL,
    expiry_date       DATE        NOT NULL,
    total_quantity    INT         NOT NULL,
    reserved_quantity INT         NOT NULL DEFAULT 0,
    blocked           BOOLEAN     NOT NULL DEFAULT FALSE,
    INDEX idx_batch_fefo (product_id, expiry_date, mfg_date),
    INDEX idx_batch_warehouse (warehouse_id),
    CONSTRAINT chk_batch_dates CHECK (expiry_date >= mfg_date),
    CONSTRAINT chk_batch_total CHECK (total_quantity >= 0),
    CONSTRAINT chk_batch_reserved CHECK (reserved_quantity >= 0 AND reserved_quantity <= total_quantity),
    CONSTRAINT fk_batch_product
        FOREIGN KEY (product_id) REFERENCES pharmaceutical_products(product_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_batch_warehouse
        FOREIGN KEY (warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 5. Vehicles
CREATE TABLE IF NOT EXISTS vehicles (
    vehicle_id             VARCHAR(32)  PRIMARY KEY,
    registration_number    VARCHAR(64)  NOT NULL UNIQUE,
    home_warehouse_id      VARCHAR(32)  NOT NULL,
    max_crate_capacity     INT          NOT NULL DEFAULT 5,
    status                 VARCHAR(32)  NOT NULL,
    supported_capabilities VARCHAR(255) NOT NULL,
    current_trip_id        VARCHAR(32)  NULL,
    last_known_location    VARCHAR(150) NULL,
    INDEX idx_vehicle_wh_status (home_warehouse_id, status),
    CONSTRAINT chk_vehicle_capacity CHECK (max_crate_capacity > 0),
    CONSTRAINT fk_vehicle_warehouse
        FOREIGN KEY (home_warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 6. Vehicle Trips
CREATE TABLE IF NOT EXISTS vehicle_trips (
    trip_id                  VARCHAR(32) PRIMARY KEY,
    vehicle_id               VARCHAR(32) NOT NULL,
    source_warehouse_id      VARCHAR(32) NOT NULL,
    total_crates             INT         NOT NULL DEFAULT 0,
    status                   VARCHAR(32) NOT NULL,
    dispatch_time            DATETIME    NULL,
    expected_completion_time DATETIME    NULL,
    actual_completion_time   DATETIME    NULL,
    current_checkpoint_index INT         NOT NULL DEFAULT 0,
    INDEX idx_trip_wh_status (source_warehouse_id, status),
    CONSTRAINT chk_trip_crates CHECK (total_crates >= 0),
    CONSTRAINT fk_trip_vehicle
        FOREIGN KEY (vehicle_id) REFERENCES vehicles(vehicle_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_trip_warehouse
        FOREIGN KEY (source_warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 7. Shipments
CREATE TABLE IF NOT EXISTS shipments (
    shipment_id                VARCHAR(32)  PRIMARY KEY,
    order_ref                  VARCHAR(100) NOT NULL,
    destination_city           VARCHAR(100) NOT NULL,
    dest_lat                   DOUBLE       NOT NULL DEFAULT 0,
    dest_lon                   DOUBLE       NOT NULL DEFAULT 0,
    product_id                 VARCHAR(32)  NOT NULL,
    batch_id                   VARCHAR(32)  NULL,
    required_quantity          INT          NOT NULL,
    required_crates            INT          NOT NULL,
    priority                   VARCHAR(32)  NOT NULL,
    expected_delivery_deadline DATETIME     NOT NULL,
    source_warehouse_id        VARCHAR(32)  NULL,
    status                     VARCHAR(32)  NOT NULL,
    registration_time          DATETIME     NOT NULL,
    delivery_time              DATETIME     NULL,
    assigned_trip_id           VARCHAR(32)  NULL,
    inspection_required        BOOLEAN      NOT NULL DEFAULT FALSE,
    inspection_reason          VARCHAR(255) NULL,
    INDEX idx_shipment_status_priority (status, priority),
    INDEX idx_shipment_wh (source_warehouse_id),
    INDEX idx_shipment_trip (assigned_trip_id),
    CONSTRAINT chk_shipment_qty CHECK (required_quantity > 0),
    CONSTRAINT chk_shipment_crates CHECK (required_crates > 0),
    CONSTRAINT fk_shipment_product
        FOREIGN KEY (product_id) REFERENCES pharmaceutical_products(product_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_shipment_primary_batch
        FOREIGN KEY (batch_id) REFERENCES product_batches(batch_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_shipment_warehouse
        FOREIGN KEY (source_warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_shipment_trip
        FOREIGN KEY (assigned_trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 8. Split-Batch FEFO Allocations per Shipment
CREATE TABLE IF NOT EXISTS shipment_batch_allocations (
    allocation_id      BIGINT      AUTO_INCREMENT PRIMARY KEY,
    shipment_id        VARCHAR(32) NOT NULL,
    batch_id           VARCHAR(32) NOT NULL,
    warehouse_id       VARCHAR(32) NOT NULL,
    allocated_quantity INT         NOT NULL,
    allocated_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_shipment_batch (shipment_id, batch_id),
    INDEX idx_sba_batch (batch_id),
    CONSTRAINT chk_sba_qty CHECK (allocated_quantity > 0),
    CONSTRAINT fk_sba_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE CASCADE,
    CONSTRAINT fk_sba_batch
        FOREIGN KEY (batch_id) REFERENCES product_batches(batch_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_sba_warehouse
        FOREIGN KEY (warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 9. Crates
CREATE TABLE IF NOT EXISTS crates (
    crate_id            VARCHAR(32) PRIMARY KEY,
    min_temp_capability DOUBLE      NOT NULL,
    max_temp_capability DOUBLE      NOT NULL,
    capacity_liters     DOUBLE      NOT NULL,
    warehouse_id        VARCHAR(32) NOT NULL,
    assigned_sensor_id  VARCHAR(32) NULL,
    status              VARCHAR(32) NOT NULL,
    current_trip_id     VARCHAR(32) NULL,
    current_shipment_id VARCHAR(32) NULL,
    INDEX idx_crate_wh_status (warehouse_id, status),
    INDEX idx_crate_shipment (current_shipment_id),
    CONSTRAINT chk_crate_temp_range CHECK (min_temp_capability < max_temp_capability),
    CONSTRAINT chk_crate_capacity CHECK (capacity_liters > 0),
    CONSTRAINT fk_crate_warehouse
        FOREIGN KEY (warehouse_id) REFERENCES warehouses(warehouse_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_crate_trip
        FOREIGN KEY (current_trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_crate_shipment
        FOREIGN KEY (current_shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 10. Shipment <-> Crate Allocation History
CREATE TABLE IF NOT EXISTS shipment_crates (
    shipment_id VARCHAR(32) NOT NULL,
    crate_id    VARCHAR(32) NOT NULL,
    PRIMARY KEY (shipment_id, crate_id),
    CONSTRAINT fk_sc_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE CASCADE,
    CONSTRAINT fk_sc_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 11. Routes (1-to-1 with Vehicle Trips)
CREATE TABLE IF NOT EXISTS routes (
    route_id                   VARCHAR(64)  PRIMARY KEY,
    trip_id                    VARCHAR(32)  NOT NULL UNIQUE,
    source_city                VARCHAR(100) NOT NULL,
    destination_cities         VARCHAR(500) NULL,
    distance_km                DOUBLE       NOT NULL DEFAULT 0,
    estimated_duration_minutes DOUBLE       NOT NULL DEFAULT 0,
    geometry_json              MEDIUMTEXT   NULL,
    CONSTRAINT chk_route_dist CHECK (distance_km >= 0),
    CONSTRAINT fk_route_trip
        FOREIGN KEY (trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE CASCADE
) ENGINE=InnoDB;

-- 12. Route Checkpoints
CREATE TABLE IF NOT EXISTS route_checkpoints (
    checkpoint_id          VARCHAR(64)  PRIMARY KEY,
    route_id               VARCHAR(64)  NOT NULL,
    seq_order              INT          NOT NULL,
    name                   VARCHAR(150) NOT NULL,
    latitude               DOUBLE       NOT NULL,
    longitude              DOUBLE       NOT NULL,
    distance_from_start_km DOUBLE       NOT NULL DEFAULT 0,
    delivery_stop          BOOLEAN      NOT NULL DEFAULT FALSE,
    associated_shipment_id VARCHAR(32)  NULL,
    expected_arrival_time  DATETIME     NULL,
    simulated_arrival_time DATETIME     NULL,
    status                 VARCHAR(32)  NOT NULL,
    INDEX idx_cp_route_seq (route_id, seq_order),
    CONSTRAINT fk_cp_route
        FOREIGN KEY (route_id) REFERENCES routes(route_id)
        ON UPDATE CASCADE ON DELETE CASCADE,
    CONSTRAINT fk_cp_shipment
        FOREIGN KEY (associated_shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 13. Sensors
CREATE TABLE IF NOT EXISTS sensors (
    sensor_id                    VARCHAR(32) PRIMARY KEY,
    crate_id                     VARCHAR(32) NULL UNIQUE,
    sensor_type                  VARCHAR(80) NOT NULL,
    status                       VARCHAR(32) NOT NULL,
    last_reading_time            DATETIME    NULL,
    last_heartbeat_time          DATETIME    NULL,
    timeout_seconds              BIGINT      NOT NULL DEFAULT 60,
    consecutive_invalid_readings INT         NOT NULL DEFAULT 0,
    INDEX idx_sensor_status (status),
    CONSTRAINT chk_sensor_timeout CHECK (timeout_seconds > 0),
    CONSTRAINT chk_sensor_invalid_cnt CHECK (consecutive_invalid_readings >= 0),
    CONSTRAINT fk_sensor_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 14. Temperature Readings
CREATE TABLE IF NOT EXISTS temperature_readings (
    reading_id  VARCHAR(32) PRIMARY KEY,
    sensor_id   VARCHAR(32) NOT NULL,
    crate_id    VARCHAR(32) NOT NULL,
    timestamp   DATETIME    NOT NULL,
    temperature DOUBLE      NULL,
    raw_value   VARCHAR(64) NULL,
    status      VARCHAR(32) NOT NULL,
    INDEX idx_reading_crate_ts (crate_id, timestamp),
    INDEX idx_reading_sensor_ts (sensor_id, timestamp),
    CONSTRAINT fk_reading_sensor
        FOREIGN KEY (sensor_id) REFERENCES sensors(sensor_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_reading_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE=InnoDB;

-- 15. Temperature Excursions
CREATE TABLE IF NOT EXISTS temperature_excursions (
    excursion_id         VARCHAR(32) PRIMARY KEY,
    crate_id             VARCHAR(32) NOT NULL,
    sensor_id            VARCHAR(32) NOT NULL,
    batch_id             VARCHAR(32) NULL,
    shipment_id          VARCHAR(32) NULL,
    trip_id              VARCHAR(32) NULL,
    observed_temperature DOUBLE      NOT NULL,
    min_permitted        DOUBLE      NOT NULL,
    max_permitted        DOUBLE      NOT NULL,
    timestamp            DATETIME    NOT NULL,
    excursion_type       VARCHAR(32) NOT NULL,
    duration_seconds     BIGINT      NOT NULL DEFAULT 0,
    INDEX idx_exc_shipment (shipment_id),
    INDEX idx_exc_crate_ts (crate_id, timestamp),
    CONSTRAINT fk_exc_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_exc_sensor
        FOREIGN KEY (sensor_id) REFERENCES sensors(sensor_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_exc_batch
        FOREIGN KEY (batch_id) REFERENCES product_batches(batch_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_exc_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_exc_trip
        FOREIGN KEY (trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 16. Sensor Fault Events
CREATE TABLE IF NOT EXISTS sensor_fault_events (
    fault_id        VARCHAR(32)  PRIMARY KEY,
    sensor_id       VARCHAR(32)  NOT NULL,
    crate_id        VARCHAR(32)  NULL,
    shipment_id     VARCHAR(32)  NULL,
    trip_id         VARCHAR(32)  NULL,
    fault_category  VARCHAR(50)  NOT NULL,
    description     TEXT         NOT NULL,
    detected_at     DATETIME     NOT NULL,
    acknowledged    BOOLEAN      NOT NULL DEFAULT FALSE,
    acknowledged_by VARCHAR(100) NULL,
    acknowledged_at DATETIME     NULL,
    resolved        BOOLEAN      NOT NULL DEFAULT FALSE,
    resolved_at     DATETIME     NULL,
    resolution_note VARCHAR(255) NULL,
    INDEX idx_fault_sensor_res (sensor_id, resolved),
    INDEX idx_fault_shipment (shipment_id),
    CONSTRAINT fk_fault_sensor
        FOREIGN KEY (sensor_id) REFERENCES sensors(sensor_id)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_fault_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_fault_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_fault_trip
        FOREIGN KEY (trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 17. System Audit / Shipment Events
CREATE TABLE IF NOT EXISTS shipment_events (
    event_id    VARCHAR(32) PRIMARY KEY,
    event_type  VARCHAR(64) NOT NULL,
    shipment_id VARCHAR(32) NULL,
    trip_id     VARCHAR(32) NULL,
    crate_id    VARCHAR(32) NULL,
    timestamp   DATETIME    NOT NULL,
    description TEXT        NOT NULL,
    INDEX idx_event_type_ts (event_type, timestamp),
    INDEX idx_event_shipment (shipment_id),
    CONSTRAINT fk_event_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(shipment_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_event_trip
        FOREIGN KEY (trip_id) REFERENCES vehicle_trips(trip_id)
        ON UPDATE CASCADE ON DELETE SET NULL,
    CONSTRAINT fk_event_crate
        FOREIGN KEY (crate_id) REFERENCES crates(crate_id)
        ON UPDATE CASCADE ON DELETE SET NULL
) ENGINE=InnoDB;

-- 18. Derived Warehouse Inventory View (avoids storing redundant inventory aggregates)
CREATE OR REPLACE VIEW warehouse_inventory_view AS
SELECT
    w.warehouse_id,
    w.name AS warehouse_name,
    w.city,
    (SELECT COUNT(*) FROM product_batches b WHERE b.warehouse_id = w.warehouse_id) AS total_batches,
    (SELECT COALESCE(SUM(b.total_quantity - b.reserved_quantity), 0)
     FROM product_batches b
     WHERE b.warehouse_id = w.warehouse_id
       AND b.blocked = FALSE
       AND b.expiry_date >= CURDATE()) AS eligible_available_stock,
    (SELECT COUNT(*) FROM crates c WHERE c.warehouse_id = w.warehouse_id AND c.status = 'AVAILABLE') AS available_crates,
    (SELECT COUNT(*) FROM vehicles v WHERE v.home_warehouse_id = w.warehouse_id AND v.status = 'AVAILABLE') AS available_vehicles,
    (SELECT COUNT(*) FROM vehicle_trips t WHERE t.source_warehouse_id = w.warehouse_id AND t.status IN ('PLANNED', 'DISPATCHED', 'IN_TRANSIT')) AS active_trips,
    (SELECT COUNT(*) FROM shipments s WHERE s.source_warehouse_id = w.warehouse_id AND s.status = 'PENDING') AS pending_shipments
FROM warehouses w;
