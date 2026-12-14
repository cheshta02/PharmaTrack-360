package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.temperature.model.TemperaturePolicy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class TemperaturePolicyDao {
    private static final String UPSERT_SQL = """
            INSERT INTO temperature_policies
                (policy_id, name, min_temp, max_temp, unit, version, effective_date, description, active)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                name = VALUES(name),
                min_temp = VALUES(min_temp),
                max_temp = VALUES(max_temp),
                unit = VALUES(unit),
                version = VALUES(version),
                effective_date = VALUES(effective_date),
                description = VALUES(description),
                active = VALUES(active)
            """;

    public void upsert(Connection conn, TemperaturePolicy policy) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, policy.getPolicyId());
            ps.setString(2, policy.getName());
            ps.setDouble(3, policy.getMinTemp());
            ps.setDouble(4, policy.getMaxTemp());
            ps.setString(5, policy.getUnit());
            ps.setString(6, policy.getVersion());
            JdbcUtils.setDateOrNull(ps, 7, policy.getEffectiveDate());
            ps.setString(8, policy.getDescription());
            ps.setBoolean(9, policy.isActive());
            ps.executeUpdate();
        }
    }

    public List<TemperaturePolicy> findAll(Connection conn) throws SQLException {
        List<TemperaturePolicy> list = new ArrayList<>();
        String sql = "SELECT policy_id, name, min_temp, max_temp, unit, version, effective_date, description, active FROM temperature_policies";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new TemperaturePolicy(
                        rs.getString("policy_id"),
                        rs.getString("name"),
                        rs.getDouble("min_temp"),
                        rs.getDouble("max_temp"),
                        rs.getString("unit"),
                        rs.getString("version"),
                        JdbcUtils.getLocalDate(rs, "effective_date"),
                        rs.getString("description"),
                        rs.getBoolean("active")
                ));
            }
        }
        return list;
    }
}
