package com.industrial.driver.api;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.ValueType;
import java.time.Instant;

/**
 * 单个点位的协议读取结果。
 */
public record ReadItemResult(
    String bindingId,
    Object rawValue,
    ValueType actualType,
    QualityCode quality,
    Instant sourceTimestamp,
    String errorCode,
    String errorMessage
) {}
