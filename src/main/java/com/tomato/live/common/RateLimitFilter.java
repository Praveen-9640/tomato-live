package com.tomato.live.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Per-instance fixed-window limit on brute-force-sensitive endpoints. */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private static final Set<String> LIMITED = Set.of("/api/auth/login", "/api/auth/register", "/api/support/ask");
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AtomicLong window = new AtomicLong();

    public RateLimitFilter(AppProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (LIMITED.contains(path)) {
            long now = Instant.now().getEpochSecond() / 60;
            long prev = window.get();
            if (prev != now && window.compareAndSet(prev, now)) {
                counts.clear();
            }
            int count = counts.merge(request.getRemoteAddr() + path, 1, Integer::sum);
            if (count > props.rateLimitPerMinute()) {
                response.setStatus(429);
                response.setContentType("application/json");
                mapper.writeValue(response.getOutputStream(), new ErrorResponse(Instant.now(), 429,
                        "RATE_LIMITED", "Too many requests, retry in a minute", path, List.of()));
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
