package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.temperature.model.Sensor;
import pharmatrack.temperature.model.SensorStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class SensorDao {
    private static final String UPSERT_SQL = """
            INSERT INTO sensors
                (sensor_id, crate_id, sensor_type, status, last_reading_time, last_heartbeat_time,
                 timeout_seconds, consecutive_invalid_readings)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                crate_id = VALUES(crate_id),
                sensor_type = VALUES(sensor_type),
                status = VALUES(status),
                last_reading_time = VALUES(last_reading_time),
                last_heartbeat_time = VALUES(last_heartbeat_time),
                timeout_seconds = VALUES(timeout_seconds),
                consecutive_invalid_readings = VALUES(consecutive_invalid_readings)
            """;

    public void upsert(Connection conn, Sensor sensor) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, sensor.getSensorId());
            JdbcUtils.setStringOrNull(ps, 2, sensor.getCrateId());
            ps.setString(3, sensor.getSensorType());
            ps.setString(4, sensor.getStatus().name());
            JdbcUtils.setTimestampOrNull(ps, 5, sensor.getLastReadingTime());
            JdbcUtils.setTimestampOrNull(ps, 6, sensor.getLastHeartbeatTime());
            ps.setLong(7, sensor.getTimeoutSeconds());
            ps.setInt(8, sensor.getConsecutiveInvalidReadings());
            ps.executeUpdate();
        }
    }

    public List<Sensor> findAll(Connection conn) throws SQLException {
        List<Sensor> list = new ArrayList<>();
        String sql = "SELECT sensor_id, crate_id, sensor_type, status, last_reading_time, last_heartbeat_time, timeout_seconds, consecutive_invalid_readings FROM sensors";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Sensor(
                        rs.getString("sensor_id"),
                        rs.getString("crate_id"),
                        rs.getString("sensor_type"),
                        SensorStatus.valueOf(rs.getString("status")),
                        JdbcUtils.getLocalDateTime(rs, "last_reading_time"),
                        JdbcUtils.getLocalDateTime(rs, "last_heartbeat_time"),
                        rs.getLong("timeout_seconds"),
                        rs.getInt("consecutive_invalid_readings")
                ));
            }
        }
        return list;
    }
}
