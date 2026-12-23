package com.industrial.driver.api;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 批量读取结果。
 */
public record ReadBatchResult(
    Instant receivedTimestamp,
    List<ReadItemResult> items,
    Duration elapsed
) {}
