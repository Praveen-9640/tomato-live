package com.tomato.live.common;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Method-security failures would otherwise fall into the catch-all 500 handler. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AccessDeniedAdvice {
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorResponse> denied(HttpServletRequest request) {
        return ResponseEntity.status(403).contentType(MediaType.APPLICATION_JSON).body(new ErrorResponse(
                Instant.now(), 403, "FORBIDDEN", "Access denied", request.getRequestURI(), List.of()));
    }
}
