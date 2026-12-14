package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.logistics.model.BatchAllocation;
import pharmatrack.logistics.model.Shipment;
import pharmatrack.logistics.model.ShipmentPriority;
import pharmatrack.logistics.model.ShipmentStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ShipmentDao {
    private static final String UPSERT_SQL = """
            INSERT INTO shipments
                (shipment_id, order_ref, destination_city, dest_lat, dest_lon, product_id, batch_id,
                 required_quantity, required_crates, priority, expected_delivery_deadline,
                 source_warehouse_id, status, registration_time, delivery_time, assigned_trip_id,
                 inspection_required, inspection_reason)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                order_ref = VALUES(order_ref),
                destination_city = VALUES(destination_city),
                dest_lat = VALUES(dest_lat),
                dest_lon = VALUES(dest_lon),
                product_id = VALUES(product_id),
                batch_id = VALUES(batch_id),
                required_quantity = VALUES(required_quantity),
                required_crates = VALUES(required_crates),
                priority = VALUES(priority),
                expected_delivery_deadline = VALUES(expected_delivery_deadline),
                source_warehouse_id = VALUES(source_warehouse_id),
                status = VALUES(status),
                registration_time = VALUES(registration_time),
                delivery_time = VALUES(delivery_time),
                assigned_trip_id = VALUES(assigned_trip_id),
                inspection_required = VALUES(inspection_required),
                inspection_reason = VALUES(inspection_reason)
            """;

    public void upsertHeader(Connection conn, Shipment shipment) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, shipment.getShipmentId());
            ps.setString(2, shipment.getOrderRef());
            ps.setString(3, shipment.getDestinationCity());
            ps.setDouble(4, shipment.getDestLat());
            ps.setDouble(5, shipment.getDestLon());
            ps.setString(6, shipment.getProductId());
            JdbcUtils.setStringOrNull(ps, 7, shipment.getBatchId());
            ps.setInt(8, shipment.getRequiredQuantity());
            ps.setInt(9, shipment.getRequiredCrates());
            ps.setString(10, shipment.getPriority().name());
            JdbcUtils.setTimestampOrNull(ps, 11, shipment.getExpectedDeliveryDeadline());
            JdbcUtils.setStringOrNull(ps, 12, shipment.getSourceWarehouseId());
            ps.setString(13, shipment.getStatus().name());
            JdbcUtils.setTimestampOrNull(ps, 14, shipment.getRegistrationTime());
            JdbcUtils.setTimestampOrNull(ps, 15, shipment.getDeliveryTime());
            JdbcUtils.setStringOrNull(ps, 16, shipment.getAssignedTripId());
            ps.setBoolean(17, shipment.isInspectionRequired());
            JdbcUtils.setStringOrNull(ps, 18, shipment.getInspectionReason());
            ps.executeUpdate();
        }
    }

    public void syncBatchAllocations(Connection conn, Shipment shipment) throws SQLException {
        try (PreparedStatement del = conn.prepareStatement("DELETE FROM shipment_batch_allocations WHERE shipment_id = ?")) {
            del.setString(1, shipment.getShipmentId());
            del.executeUpdate();
        }
        List<BatchAllocation> allocations = shipment.getBatchAllocations();
        if (allocations.isEmpty() && shipment.getBatchId() != null && shipment.getSourceWarehouseId() != null
                && (shipment.getStatus() == ShipmentStatus.ALLOCATED
                || shipment.getStatus() == ShipmentStatus.IN_TRANSIT
                || shipment.getStatus() == ShipmentStatus.DELIVERED)) {
            allocations = List.of(new BatchAllocation(
                    shipment.getBatchId(), shipment.getSourceWarehouseId(), shipment.getRequiredQuantity()));
        }
        if (!allocations.isEmpty()) {
            String insSql = "INSERT INTO shipment_batch_allocations (shipment_id, batch_id, warehouse_id, allocated_quantity) VALUES (?, ?, ?, ?)";
            try (PreparedStatement ins = conn.prepareStatement(insSql)) {
                for (BatchAllocation a : allocations) {
                    ins.setString(1, shipment.getShipmentId());
                    ins.setString(2, a.getBatchId());
                    ins.setString(3, a.getWarehouseId());
                    ins.setInt(4, a.getQuantity());
                    ins.addBatch();
                }
                ins.executeBatch();
            }
        }
    }

    public void syncAllocatedCrates(Connection conn, Shipment shipment) throws SQLException {
        try (PreparedStatement del = conn.prepareStatement("DELETE FROM shipment_crates WHERE shipment_id = ?")) {
            del.setString(1, shipment.getShipmentId());
            del.executeUpdate();
        }
        if (!shipment.getAllocatedCrateIds().isEmpty()) {
            String insSql = "INSERT INTO shipment_crates (shipment_id, crate_id) VALUES (?, ?)";
            try (PreparedStatement ins = conn.prepareStatement(insSql)) {
                for (String crateId : shipment.getAllocatedCrateIds()) {
                    ins.setString(1, shipment.getShipmentId());
                    ins.setString(2, crateId);
                    ins.addBatch();
                }
                ins.executeBatch();
            }
        }
    }

    public List<Shipment> findAll(Connection conn) throws SQLException {
        Map<String, List<BatchAllocation>> allocByShipment = loadBatchAllocations(conn);
        Map<String, List<String>> cratesByShipment = loadAllocatedCrates(conn);

        List<Shipment> list = new ArrayList<>();
        String sql = """
                SELECT shipment_id, order_ref, destination_city, dest_lat, dest_lon, product_id, batch_id,
                       required_quantity, required_crates, priority, expected_delivery_deadline,
                       source_warehouse_id, status, registration_time, delivery_time, assigned_trip_id,
                       inspection_required, inspection_reason
                FROM shipments
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString("shipment_id");
                list.add(new Shipment(
                        id,
                        rs.getString("order_ref"),
                        rs.getString("destination_city"),
                        rs.getDouble("dest_lat"),
                        rs.getDouble("dest_lon"),
                        rs.getString("product_id"),
                        rs.getString("batch_id"),
                        rs.getInt("required_quantity"),
                        rs.getInt("required_crates"),
                        ShipmentPriority.valueOf(rs.getString("priority")),
                        JdbcUtils.getLocalDateTime(rs, "expected_delivery_deadline"),
                        rs.getString("source_warehouse_id"),
                        ShipmentStatus.valueOf(rs.getString("status")),
                        JdbcUtils.getLocalDateTime(rs, "registration_time"),
                        JdbcUtils.getLocalDateTime(rs, "delivery_time"),
                        cratesByShipment.getOrDefault(id, List.of()),
                        allocByShipment.getOrDefault(id, List.of()),
                        rs.getString("assigned_trip_id"),
                        rs.getBoolean("inspection_required"),
                        rs.getString("inspection_reason")
                ));
            }
        }
        return list;
    }

    private Map<String, List<BatchAllocation>> loadBatchAllocations(Connection conn) throws SQLException {
        Map<String, List<BatchAllocation>> map = new HashMap<>();
        String sql = "SELECT shipment_id, batch_id, warehouse_id, allocated_quantity FROM shipment_batch_allocations ORDER BY allocation_id";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String sId = rs.getString("shipment_id");
                map.computeIfAbsent(sId, k -> new ArrayList<>()).add(new BatchAllocation(
                        rs.getString("batch_id"),
                        rs.getString("warehouse_id"),
                        rs.getInt("allocated_quantity")
                ));
            }
        }
        return map;
    }

    private Map<String, List<String>> loadAllocatedCrates(Connection conn) throws SQLException {
        Map<String, List<String>> map = new HashMap<>();
        String sql = "SELECT shipment_id, crate_id FROM shipment_crates ORDER BY shipment_id, crate_id";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                map.computeIfAbsent(rs.getString("shipment_id"), k -> new ArrayList<>())
                        .add(rs.getString("crate_id"));
            }
        }
        return map;
    }
}
