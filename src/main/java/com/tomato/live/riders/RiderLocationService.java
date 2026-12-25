package com.tomato.live.riders;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import com.tomato.live.config.AppProperties;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class RiderLocationService {
    public record RiderFix(double lat, double lng, Double speedKmh, Instant lastSeenAt, boolean online) {
    }

    private final JdbcClient jdbc;
    private final AppProperties props;
    private final ApplicationEventPublisher events;

    public RiderLocationService(JdbcClient jdbc, AppProperties props, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.props = props;
        this.events = events;
    }

    /** One statement and one row per rider, however often the rider pings. */
    public void record(UUID riderId, double lat, double lng) {
        int rows = jdbc.sql("""
                INSERT INTO rider_locations AS prev (rider_id, location, last_seen_at)
                SELECT id, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, clock_timestamp()
                FROM riders WHERE id = :id
                ON CONFLICT (rider_id) DO UPDATE SET
                  speed_kmh = CASE
                    WHEN EXTRACT(EPOCH FROM (excluded.last_seen_at - prev.last_seen_at)) > 60 THEN NULL
                    WHEN EXTRACT(EPOCH FROM (excluded.last_seen_at - prev.last_seen_at)) < 1 THEN prev.speed_kmh
                    ELSE COALESCE(
                      0.7 * prev.speed_kmh + 0.3 * ST_Distance(prev.location, excluded.location) * 3.6
                        / EXTRACT(EPOCH FROM (excluded.last_seen_at - prev.last_seen_at)),
                      ST_Distance(prev.location, excluded.location) * 3.6
                        / EXTRACT(EPOCH FROM (excluded.last_seen_at - prev.last_seen_at)))
                    END,
                  location = excluded.location,
                  last_seen_at = excluded.last_seen_at""")
                .param("id", riderId).param("lat", lat).param("lng", lng).update();
        if (rows == 0) {
            throw ApiException.notFound("Rider");
        }
        events.publishEvent(new RiderMoved(riderId));
    }

    public Optional<RiderFix> latest(UUID riderId) {
        return jdbc.sql("""
                SELECT ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng, speed_kmh, last_seen_at,
                       last_seen_at > clock_timestamp() - make_interval(secs => :offline) AS online
                FROM rider_locations WHERE rider_id = :id""")
                .param("id", riderId).param("offline", props.riderOfflineSeconds())
                .query((rs, n) -> new RiderFix(rs.getDouble("lat"), rs.getDouble("lng"),
                        rs.getObject("speed_kmh", Double.class), Db.instant(rs, "last_seen_at"),
                        rs.getBoolean("online")))
                .optional();
    }
}
