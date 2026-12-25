package com.tomato.live.tracking;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Geo;
import com.tomato.live.common.Geo.Point;
import com.tomato.live.config.AppProperties;
import com.tomato.live.riders.RiderLocationService;
import com.tomato.live.riders.RiderLocationService.RiderFix;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class EtaService {
    /** minutes is null when it cannot be determined; basis says why or how. */
    public record Eta(Integer minutes, String basis) {
    }

    public record State(UUID orderId, String status, UUID customerId, UUID riderId, RiderFix fix, Eta eta) {
    }

    private final JdbcClient jdbc;
    private final RiderLocationService locations;
    private final AppProperties props;

    public EtaService(JdbcClient jdbc, RiderLocationService locations, AppProperties props) {
        this.jdbc = jdbc;
        this.locations = locations;
        this.props = props;
    }

    public State state(UUID orderId) {
        var rows = jdbc.sql("""
                SELECT o.status, o.customer_id, o.rider_id,
                       ST_Y(r.location::geometry) AS rlat, ST_X(r.location::geometry) AS rlng,
                       ST_Y(o.delivery_location::geometry) AS dlat, ST_X(o.delivery_location::geometry) AS dlng
                FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id = :id""")
                .param("id", orderId).query().listOfRows();
        if (rows.isEmpty()) {
            throw ApiException.notFound("Order");
        }
        Map<String, Object> row = rows.get(0);
        String status = (String) row.get("status");
        UUID riderId = (UUID) row.get("rider_id");
        Optional<RiderFix> fix = riderId == null ? Optional.empty() : locations.latest(riderId);
        Eta eta = eta(status, fix, point(row, "rlat", "rlng"), point(row, "dlat", "dlng"));
        return new State(orderId, status, (UUID) row.get("customer_id"), riderId, fix.orElse(null), eta);
    }

    private Eta eta(String status, Optional<RiderFix> fix, Point restaurant, Point delivery) {
        if (status.equals("DELIVERED") || status.equals("CANCELLED")) {
            return new Eta(null, "order is " + status);
        }
        if (fix.isEmpty()) {
            return new Eta(null, "no rider location is available");
        }
        if (!fix.get().online()) {
            return new Eta(null, "the rider location is out of date");
        }
        Point rider = new Point(fix.get().lat(), fix.get().lng());
        boolean pickedUp = status.equals("PICKED_UP");
        int minutes = pickedUp
                ? Geo.etaMinutes(props.etaAverageSpeedKmh(), props.routeFactor(), rider, delivery)
                : Geo.etaMinutes(props.etaAverageSpeedKmh(), props.routeFactor(), rider, restaurant, delivery);
        return new Eta(minutes, pickedUp ? "rider to customer" : "rider to restaurant to customer");
    }

    private Point point(Map<String, Object> row, String lat, String lng) {
        return new Point((Double) row.get(lat), (Double) row.get(lng));
    }
}
