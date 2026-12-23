package com.industrial.common.model;

import java.time.Instant;

/**
 * 平台统一变量数据值对象。
 */
public record TagValue(
    String tagId,
    Object rawValue,
    Object engineeringValue,
    ValueType valueType,
    QualityCode quality,
    Instant sourceTimestamp,
    Instant receivedTimestamp,
    String sourceId,
    String errorCode
) {
    public boolean isGood() {
        return quality == QualityCode.GOOD;
    }
}
