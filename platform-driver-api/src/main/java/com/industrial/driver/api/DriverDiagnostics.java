package com.industrial.driver.api;

import java.time.Instant;
import java.util.Map;

public record DriverDiagnostics(
    ConnectionState state,
    Instant lastSuccessTime,
    long totalReads,
    long failedReads,
    Map<String, Object> details
) {
    public static DriverDiagnostics empty() {
        return new DriverDiagnostics(ConnectionState.IDLE, null, 0, 0, Map.of());
    }
}
