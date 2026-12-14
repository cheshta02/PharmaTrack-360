package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.logistics.model.ShipmentEvent;
import pharmatrack.temperature.model.SensorFaultCategory;
import pharmatrack.temperature.model.SensorFaultEvent;
import pharmatrack.temperature.model.TemperatureExcursion;
import pharmatrack.temperature.model.TemperatureReading;
import pharmatrack.temperature.model.TemperatureStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class TelemetryDao {
    private static final String UPSERT_READING_SQL = """
            INSERT INTO temperature_readings (reading_id, sensor_id, crate_id, timestamp, temperature, raw_value, status)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                temperature = VALUES(temperature),
                raw_value = VALUES(raw_value),
                status = VALUES(status)
            """;

    private static final String UPSERT_EXCURSION_SQL = """
            INSERT INTO temperature_excursions
                (excursion_id, crate_id, sensor_id, batch_id, shipment_id, trip_id,
                 observed_temperature, min_permitted, max_permitted, timestamp, excursion_type, duration_seconds)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                duration_seconds = VALUES(duration_seconds)
            """;

    private static final String UPSERT_FAULT_SQL = """
            INSERT INTO sensor_fault_events
                (fault_id, sensor_id, crate_id, shipment_id, trip_id, fault_category, description,
                 detected_at, acknowledged, acknowledged_by, acknowledged_at, resolved, resolved_at, resolution_note)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                acknowledged = VALUES(acknowledged),
                acknowledged_by = VALUES(acknowledged_by),
                acknowledged_at = VALUES(acknowledged_at),
                resolved = VALUES(resolved),
                resolved_at = VALUES(resolved_at),
                resolution_note = VALUES(resolution_note)
            """;

    private static final String UPSERT_EVENT_SQL = """
            INSERT INTO shipment_events (event_id, event_type, shipment_id, trip_id, crate_id, timestamp, description)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                description = VALUES(description)
            """;

    public void upsertReading(Connection conn, TemperatureReading r) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_READING_SQL)) {
            ps.setString(1, r.getReadingId());
            ps.setString(2, r.getSensorId());
            ps.setString(3, r.getCrateId());
            JdbcUtils.setTimestampOrNull(ps, 4, r.getTimestamp());
            JdbcUtils.setDoubleOrNull(ps, 5, r.getTemperature());
            JdbcUtils.setStringOrNull(ps, 6, r.getRawValue());
            ps.setString(7, r.getStatus().name());
            ps.executeUpdate();
        }
    }

    public List<TemperatureReading> findAllReadings(Connection conn) throws SQLException {
        List<TemperatureReading> list = new ArrayList<>();
        String sql = "SELECT reading_id, sensor_id, crate_id, timestamp, temperature, raw_value, status FROM temperature_readings ORDER BY timestamp";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new TemperatureReading(
                        rs.getString("reading_id"),
                        rs.getString("sensor_id"),
                        rs.getString("crate_id"),
                        JdbcUtils.getLocalDateTime(rs, "timestamp"),
                        JdbcUtils.getDoubleOrNaN(rs, "temperature"),
                        TemperatureStatus.valueOf(rs.getString("status")),
                        rs.getString("raw_value")
                ));
            }
        }
        return list;
    }

    public void upsertExcursion(Connection conn, TemperatureExcursion e) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_EXCURSION_SQL)) {
            ps.setString(1, e.getExcursionId());
            ps.setString(2, e.getCrateId());
            ps.setString(3, e.getSensorId());
            JdbcUtils.setStringOrNull(ps, 4, e.getBatchId());
            JdbcUtils.setStringOrNull(ps, 5, e.getShipmentId());
            JdbcUtils.setStringOrNull(ps, 6, e.getTripId());
            ps.setDouble(7, e.getObservedTemperature());
            ps.setDouble(8, e.getMinPermitted());
            ps.setDouble(9, e.getMaxPermitted());
            JdbcUtils.setTimestampOrNull(ps, 10, e.getTimestamp());
            ps.setString(11, e.getExcursionType().name());
            ps.setLong(12, e.getDurationSeconds());
            ps.executeUpdate();
        }
    }

    public List<TemperatureExcursion> findAllExcursions(Connection conn) throws SQLException {
        List<TemperatureExcursion> list = new ArrayList<>();
        String sql = "SELECT excursion_id, crate_id, sensor_id, batch_id, shipment_id, trip_id, observed_temperature, min_permitted, max_permitted, timestamp, excursion_type, duration_seconds FROM temperature_excursions ORDER BY timestamp";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new TemperatureExcursion(
                        rs.getString("excursion_id"),
                        rs.getString("crate_id"),
                        rs.getString("sensor_id"),
                        rs.getString("batch_id"),
                        rs.getString("shipment_id"),
                        rs.getString("trip_id"),
                        rs.getDouble("observed_temperature"),
                        rs.getDouble("min_permitted"),
                        rs.getDouble("max_permitted"),
                        JdbcUtils.getLocalDateTime(rs, "timestamp"),
                        TemperatureStatus.valueOf(rs.getString("excursion_type")),
                        rs.getLong("duration_seconds")
                ));
            }
        }
        return list;
    }

    public void upsertSensorFault(Connection conn, SensorFaultEvent f) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_FAULT_SQL)) {
            ps.setString(1, f.getFaultId());
            ps.setString(2, f.getSensorId());
            JdbcUtils.setStringOrNull(ps, 3, f.getCrateId());
            JdbcUtils.setStringOrNull(ps, 4, f.getShipmentId());
            JdbcUtils.setStringOrNull(ps, 5, f.getTripId());
            ps.setString(6, f.getFaultCategory().name());
            ps.setString(7, f.getDescription());
            JdbcUtils.setTimestampOrNull(ps, 8, f.getDetectedAt());
            ps.setBoolean(9, f.isAcknowledged());
            JdbcUtils.setStringOrNull(ps, 10, f.getAcknowledgedBy());
            JdbcUtils.setTimestampOrNull(ps, 11, f.getAcknowledgedAt());
            ps.setBoolean(12, f.isResolved());
            JdbcUtils.setTimestampOrNull(ps, 13, f.getResolvedAt());
            JdbcUtils.setStringOrNull(ps, 14, f.getResolutionNote());
            ps.executeUpdate();
        }
    }

    public List<SensorFaultEvent> findAllSensorFaults(Connection conn) throws SQLException {
        List<SensorFaultEvent> list = new ArrayList<>();
        String sql = "SELECT fault_id, sensor_id, crate_id, shipment_id, trip_id, fault_category, description, detected_at, acknowledged, acknowledged_by, acknowledged_at, resolved, resolved_at, resolution_note FROM sensor_fault_events ORDER BY detected_at";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new SensorFaultEvent(
                        rs.getString("fault_id"),
                        rs.getString("sensor_id"),
                        rs.getString("crate_id"),
                        rs.getString("shipment_id"),
                        rs.getString("trip_id"),
                        SensorFaultCategory.valueOf(rs.getString("fault_category")),
                        rs.getString("description"),
                        JdbcUtils.getLocalDateTime(rs, "detected_at"),
                        rs.getBoolean("acknowledged"),
                        rs.getString("acknowledged_by"),
                        JdbcUtils.getLocalDateTime(rs, "acknowledged_at"),
                        rs.getBoolean("resolved"),
                        JdbcUtils.getLocalDateTime(rs, "resolved_at"),
                        rs.getString("resolution_note")
                ));
            }
        }
        return list;
    }

    public void upsertShipmentEvent(Connection conn, ShipmentEvent evt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_EVENT_SQL)) {
            ps.setString(1, evt.getEventId());
            ps.setString(2, evt.getEventType());
            JdbcUtils.setStringOrNull(ps, 3, evt.getShipmentId());
            JdbcUtils.setStringOrNull(ps, 4, evt.getTripId());
            JdbcUtils.setStringOrNull(ps, 5, evt.getCrateId());
            JdbcUtils.setTimestampOrNull(ps, 6, evt.getTimestamp());
            ps.setString(7, evt.getDescription());
            ps.executeUpdate();
        }
    }

    public List<ShipmentEvent> findAllShipmentEvents(Connection conn) throws SQLException {
        List<ShipmentEvent> list = new ArrayList<>();
        String sql = "SELECT event_id, event_type, shipment_id, trip_id, crate_id, timestamp, description FROM shipment_events ORDER BY timestamp";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new ShipmentEvent(
                        rs.getString("event_id"),
                        rs.getString("event_type"),
                        rs.getString("shipment_id"),
                        rs.getString("trip_id"),
                        rs.getString("crate_id"),
                        JdbcUtils.getLocalDateTime(rs, "timestamp"),
                        rs.getString("description")
                ));
            }
        }
        return list;
    }
}
