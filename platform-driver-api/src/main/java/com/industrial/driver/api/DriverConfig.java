package com.industrial.driver.api;

import java.time.Duration;
import java.util.Map;

/**
 * 单个 DataSource 对应的隔离驱动配置。
 */
public record DriverConfig(
    String dataSourceId,
    Map<String, Object> connectionProperties,
    Duration connectTimeout,
    Duration readTimeout
) {}
