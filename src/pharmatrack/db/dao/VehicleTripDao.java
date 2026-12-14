package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.json.ObjectMapper;
import pharmatrack.json.TypeReference;
import pharmatrack.logistics.model.CheckpointStatus;
import pharmatrack.logistics.model.Route;
import pharmatrack.logistics.model.RouteCheckpoint;
import pharmatrack.logistics.model.Shipment;
import pharmatrack.logistics.model.TripStatus;
import pharmatrack.logistics.model.VehicleTrip;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class VehicleTripDao {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String UPSERT_TRIP_SQL = """
            INSERT INTO vehicle_trips
                (trip_id, vehicle_id, source_warehouse_id, total_crates, status,
                 dispatch_time, expected_completion_time, actual_completion_time, current_checkpoint_index)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                vehicle_id = VALUES(vehicle_id),
                source_warehouse_id = VALUES(source_warehouse_id),
                total_crates = VALUES(total_crates),
                status = VALUES(status),
                dispatch_time = VALUES(dispatch_time),
                expected_completion_time = VALUES(expected_completion_time),
                actual_completion_time = VALUES(actual_completion_time),
                current_checkpoint_index = VALUES(current_checkpoint_index)
            """;

    private static final String UPSERT_ROUTE_SQL = """
            INSERT INTO routes
                (route_id, trip_id, source_city, destination_cities, distance_km, estimated_duration_minutes, geometry_json)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                trip_id = VALUES(trip_id),
                source_city = VALUES(source_city),
                destination_cities = VALUES(destination_cities),
                distance_km = VALUES(distance_km),
                estimated_duration_minutes = VALUES(estimated_duration_minutes),
                geometry_json = VALUES(geometry_json)
            """;

    private static final String UPSERT_CP_SQL = """
            INSERT INTO route_checkpoints
                (checkpoint_id, route_id, seq_order, name, latitude, longitude, distance_from_start_km,
                 delivery_stop, associated_shipment_id, expected_arrival_time, simulated_arrival_time, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                route_id = VALUES(route_id),
                seq_order = VALUES(seq_order),
                name = VALUES(name),
                latitude = VALUES(latitude),
                longitude = VALUES(longitude),
                distance_from_start_km = VALUES(distance_from_start_km),
                delivery_stop = VALUES(delivery_stop),
                associated_shipment_id = VALUES(associated_shipment_id),
                expected_arrival_time = VALUES(expected_arrival_time),
                simulated_arrival_time = VALUES(simulated_arrival_time),
                status = VALUES(status)
            """;

    public void upsertTripHeader(Connection conn, VehicleTrip trip) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_TRIP_SQL)) {
            ps.setString(1, trip.getTripId());
            ps.setString(2, trip.getVehicleId());
            ps.setString(3, trip.getSourceWarehouseId());
            ps.setInt(4, trip.getTotalCrates());
            ps.setString(5, trip.getStatus().name());
            JdbcUtils.setTimestampOrNull(ps, 6, trip.getDispatchTime());
            JdbcUtils.setTimestampOrNull(ps, 7, trip.getExpectedCompletionTime());
            JdbcUtils.setTimestampOrNull(ps, 8, trip.getActualCompletionTime());
            ps.setInt(9, trip.getCurrentCheckpointIndex());
            ps.executeUpdate();
        }
    }

    public void upsertRouteAndCheckpoints(Connection conn, VehicleTrip trip) throws SQLException {
        Route route = trip.getRoute();
        if (route == null) return;

        try (PreparedStatement ps = conn.prepareStatement(UPSERT_ROUTE_SQL)) {
            ps.setString(1, route.getRouteId());
            ps.setString(2, trip.getTripId());
            ps.setString(3, route.getSourceCity());
            ps.setString(4, String.join("|", route.getDestinationCities()));
            ps.setDouble(5, route.getDistanceKm());
            ps.setDouble(6, route.getEstimatedDurationMinutes());
            ps.setString(7, JSON.toJson(route.getGeometryCoordinates(), 0));
            ps.executeUpdate();
        }

        List<RouteCheckpoint> cps = route.getCheckpoints();
        if (!cps.isEmpty()) {
            try (PreparedStatement ps = conn.prepareStatement(UPSERT_CP_SQL)) {
                for (int i = 0; i < cps.size(); i++) {
                    RouteCheckpoint cp = cps.get(i);
                    ps.setString(1, cp.getCheckpointId());
                    ps.setString(2, route.getRouteId());
                    ps.setInt(3, i);
                    ps.setString(4, cp.getName());
                    ps.setDouble(5, cp.getLatitude());
                    ps.setDouble(6, cp.getLongitude());
                    ps.setDouble(7, cp.getDistanceFromStartKm());
                    ps.setBoolean(8, cp.isDeliveryStop());
                    JdbcUtils.setStringOrNull(ps, 9, cp.getAssociatedShipmentId());
                    JdbcUtils.setTimestampOrNull(ps, 10, cp.getExpectedArrivalTime());
                    JdbcUtils.setTimestampOrNull(ps, 11, cp.getSimulatedArrivalTime());
                    ps.setString(12, cp.getStatus().name());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
    }

    public List<VehicleTrip> findAll(Connection conn, List<Shipment> loadedShipments) throws SQLException {
        Map<String, List<String>> shipmentIdsByTrip = new HashMap<>();
        Map<String, Set<String>> crateIdsByTrip = new HashMap<>();
        for (Shipment s : loadedShipments) {
            if (s.getAssignedTripId() != null) {
                shipmentIdsByTrip.computeIfAbsent(s.getAssignedTripId(), k -> new ArrayList<>()).add(s.getShipmentId());
                crateIdsByTrip.computeIfAbsent(s.getAssignedTripId(), k -> new LinkedHashSet<>()).addAll(s.getAllocatedCrateIds());
            }
        }

        Map<String, Route> routesByTrip = loadRoutes(conn);

        List<VehicleTrip> trips = new ArrayList<>();
        String sql = "SELECT trip_id, vehicle_id, source_warehouse_id, total_crates, status, dispatch_time, expected_completion_time, actual_completion_time, current_checkpoint_index FROM vehicle_trips";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String tripId = rs.getString("trip_id");
                List<String> sIds = shipmentIdsByTrip.getOrDefault(tripId, List.of());
                List<String> cIds = new ArrayList<>(crateIdsByTrip.getOrDefault(tripId, Set.of()));
                trips.add(new VehicleTrip(
                        tripId,
                        rs.getString("vehicle_id"),
                        rs.getString("source_warehouse_id"),
                        sIds,
                        cIds,
                        routesByTrip.get(tripId),
                        rs.getInt("total_crates"),
                        TripStatus.valueOf(rs.getString("status")),
                        JdbcUtils.getLocalDateTime(rs, "dispatch_time"),
                        JdbcUtils.getLocalDateTime(rs, "expected_completion_time"),
                        JdbcUtils.getLocalDateTime(rs, "actual_completion_time"),
                        rs.getInt("current_checkpoint_index")
                ));
            }
        }
        return trips;
    }

    private Map<String, Route> loadRoutes(Connection conn) throws SQLException {
        Map<String, List<RouteCheckpoint>> cpsByRoute = loadCheckpoints(conn);
        Map<String, Route> routesByTrip = new HashMap<>();
        String sql = "SELECT route_id, trip_id, source_city, destination_cities, distance_km, estimated_duration_minutes, geometry_json FROM routes";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String routeId = rs.getString("route_id");
                String tripId = rs.getString("trip_id");
                String destRaw = rs.getString("destination_cities");
                List<String> dests = (destRaw != null && !destRaw.isEmpty())
                        ? Arrays.asList(destRaw.split("\\|"))
                        : List.of();
                List<double[]> geometry = List.of();
                String geomJson = rs.getString("geometry_json");
                if (geomJson != null && !geomJson.trim().isEmpty()) {
                    try {
                        List<double[]> parsed = JSON.readValue(geomJson, new TypeReference<>() {});
                        if (parsed != null) geometry = parsed;
                    } catch (Exception ignored) {
                    }
                }
                routesByTrip.put(tripId, new Route(
                        routeId,
                        rs.getString("source_city"),
                        dests,
                        rs.getDouble("distance_km"),
                        rs.getDouble("estimated_duration_minutes"),
                        geometry,
                        cpsByRoute.getOrDefault(routeId, List.of())
                ));
            }
        }
        return routesByTrip;
    }

    private Map<String, List<RouteCheckpoint>> loadCheckpoints(Connection conn) throws SQLException {
        Map<String, List<RouteCheckpoint>> map = new HashMap<>();
        String sql = """
                SELECT checkpoint_id, route_id, name, latitude, longitude, distance_from_start_km,
                       delivery_stop, associated_shipment_id, expected_arrival_time, simulated_arrival_time, status
                FROM route_checkpoints
                ORDER BY route_id, seq_order
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String routeId = rs.getString("route_id");
                map.computeIfAbsent(routeId, k -> new ArrayList<>()).add(new RouteCheckpoint(
                        rs.getString("checkpoint_id"),
                        rs.getString("name"),
                        rs.getDouble("latitude"),
                        rs.getDouble("longitude"),
                        rs.getDouble("distance_from_start_km"),
                        rs.getBoolean("delivery_stop"),
                        rs.getString("associated_shipment_id"),
                        JdbcUtils.getLocalDateTime(rs, "expected_arrival_time"),
                        JdbcUtils.getLocalDateTime(rs, "simulated_arrival_time"),
                        CheckpointStatus.valueOf(rs.getString("status"))
                ));
            }
        }
        return map;
    }
}
