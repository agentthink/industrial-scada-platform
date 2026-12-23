package com.industrial.tag;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.driver.api.ReadItemResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class ValueConverterAndCacheTest {

    @Test
    void shouldScaleAndNeverCoerceNullToZero() {
        Instant now = Instant.now();
        TagValue good = ValueConverter.convert(
            "t1", "ds1", ValueType.FLOAT64,
            new BigDecimal("0.1"), BigDecimal.ZERO,
            new ReadItemResult("b1", 356, ValueType.INT16, QualityCode.GOOD, null, null, null),
            now
        );
        assertEquals(QualityCode.GOOD, good.quality());
        assertEquals(35.6, (Double) good.engineeringValue(), 0.0001);

        TagValue nullRaw = ValueConverter.convert(
            "t1", "ds1", ValueType.FLOAT64,
            BigDecimal.ONE, BigDecimal.ZERO,
            new ReadItemResult("b1", null, ValueType.INT16, QualityCode.GOOD, null, null, null),
            now
        );
        assertEquals(QualityCode.UNCERTAIN, nullRaw.quality());
        assertNull(nullRaw.engineeringValue());
    }

    @Test
    void shouldPreserveLastKnownValueOnCommLostButUpdateQualityAndTimestamp() {
        InMemoryTagCache cache = new InMemoryTagCache();
        Instant t1 = Instant.parse("2026-11-29T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-29T10:00:05Z");

        cache.put(new TagValue("t1", 42, 42.0, ValueType.FLOAT64, QualityCode.GOOD, null, t1, "ds1", null));
        cache.put(new TagValue("t1", null, null, ValueType.FLOAT64, QualityCode.COMM_LOST, null, t2, "ds1", "COMM_LOST"));

        TagValue latest = cache.get("t1").orElseThrow();
        assertEquals(QualityCode.COMM_LOST, latest.quality());
        assertEquals(42.0, latest.engineeringValue());
        assertEquals(t2, latest.receivedTimestamp());
    }
}
