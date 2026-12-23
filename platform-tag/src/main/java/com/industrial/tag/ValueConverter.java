package com.industrial.tag;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.driver.api.ReadItemResult;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 工程值转换器：执行倍率/偏移转换，严禁将 null 强制转为 0 或将非 GOOD 质量码伪装为 GOOD。
 */
public final class ValueConverter {
    private ValueConverter() {}

    public static TagValue convert(
        String tagId,
        String dataSourceId,
        ValueType targetType,
        BigDecimal scale,
        BigDecimal offset,
        ReadItemResult item,
        Instant receivedTimestamp
    ) {
        if (item.quality() != QualityCode.GOOD) {
            return new TagValue(
                tagId,
                item.rawValue(),
                null,
                targetType,
                item.quality(),
                item.sourceTimestamp(),
                receivedTimestamp,
                dataSourceId,
                item.errorCode()
            );
        }

        Object raw = item.rawValue();
        if (raw == null) {
            return new TagValue(
                tagId, null, null, targetType, QualityCode.UNCERTAIN,
                item.sourceTimestamp(), receivedTimestamp, dataSourceId, "NULL_RAW_VALUE"
            );
        }

        if (raw instanceof Number n && !Double.isFinite(n.doubleValue())) {
            return new TagValue(
                tagId, raw, null, targetType, QualityCode.UNCERTAIN,
                item.sourceTimestamp(), receivedTimestamp, dataSourceId, "NON_FINITE_NUMBER"
            );
        }

        Object eng = applyScaleAndOffset(raw, targetType, scale, offset);
        return new TagValue(
            tagId, raw, eng, targetType, QualityCode.GOOD,
            item.sourceTimestamp(), receivedTimestamp, dataSourceId, null
        );
    }

    private static Object applyScaleAndOffset(Object raw, ValueType targetType, BigDecimal scale, BigDecimal offset) {
        if (targetType == ValueType.BOOLEAN) {
            if (raw instanceof Boolean b) return b;
            if (raw instanceof Number n) return n.doubleValue() != 0.0;
            return Boolean.parseBoolean(raw.toString());
        }
        if (raw instanceof Number n && (scale != null || offset != null)) {
            BigDecimal s = scale == null ? BigDecimal.ONE : scale;
            BigDecimal o = offset == null ? BigDecimal.ZERO : offset;
            if (s.compareTo(BigDecimal.ONE) == 0 && o.compareTo(BigDecimal.ZERO) == 0) {
                return raw;
            }
            return BigDecimal.valueOf(n.doubleValue()).multiply(s).add(o).doubleValue();
        }
        return raw;
    }
}
