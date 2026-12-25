package com.tomato.live.admin;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {
    private final JdbcClient jdbc;

    public AdminController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/stats")
    Map<String, Object> stats() {
        return Map.of(
                "orders", rows("SELECT status, count(*) AS count FROM orders GROUP BY status"),
                "offers", rows("SELECT status, count(*) AS count FROM rider_offers GROUP BY status"),
                "capacity_violations", rows("SELECT id FROM riders WHERE active_load > capacity"),
                "duplicate_assignments", rows("""
                        SELECT order_id FROM rider_offers WHERE status = 'ACCEPTED'
                        GROUP BY order_id HAVING count(*) > 1"""),
                "average_dispatch_seconds", rows("""
                        SELECT avg(EXTRACT(EPOCH FROM (assigned_at - ready_at))) AS seconds
                        FROM orders WHERE assigned_at IS NOT NULL"""));
    }

    @GetMapping("/dispatch/jobs")
    List<Map<String, Object>> jobs() {
        return rows("""
                SELECT id, order_id, status, run_at, attempts, failures, last_error
                FROM dispatch_jobs WHERE status <> 'COMPLETED' ORDER BY run_at LIMIT 200""");
    }

    @GetMapping("/delays")
    List<Map<String, Object>> delays() {
        return rows("""
                SELECT category, count(*) AS orders, max(created_at) AS latest
                FROM delay_classifications GROUP BY category ORDER BY orders DESC""");
    }

    private List<Map<String, Object>> rows(String sql) {
        return jdbc.sql(sql).query().listOfRows();
    }
}
