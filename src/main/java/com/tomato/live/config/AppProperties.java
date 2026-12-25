package com.tomato.live.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app")
public record AppProperties(
        @NotBlank @Size(min = 32) String jwtSecret,
        Duration jwtExpiration,
        @NotBlank String webhookSecret,
        @Min(1) int webhookToleranceSeconds,
        boolean evalEnabled,
        @Positive double dispatchRadiusKm,
        @Min(1) int offerTimeoutSeconds,
        @Min(1) int riderOfflineSeconds,
        @Min(0) int declineCooldownSeconds,
        @Positive double etaAverageSpeedKmh,
        @Positive double routeFactor,
        @Min(1) int rateLimitPerMinute,
        String adminEmail,
        String adminPassword) {
}
