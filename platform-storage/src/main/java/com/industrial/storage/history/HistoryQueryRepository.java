package com.industrial.storage.history;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 历史趋势查询仓储：支持原始点位查询及按时间桶降采样聚合。
 */
@Repository
public class HistoryQueryRepository {
    private final JdbcTemplate jdbc;

    public record HistoryPoint(
        Instant timestamp,
        Double numericValue,
        String textValue,
        String quality
    ) {}

    public record AggregatedPoint(
        Instant bucket,
        Double avgValue,
        Double minValue,
        Double maxValue,
        long sampleCount
    ) {}

    public HistoryQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<HistoryPoint> queryRaw(UUID tagId, Instant from, Instant to, int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 10_000);
        return jdbc.query(
            """
            SELECT received_timestamp, numeric_value, text_value, quality
            FROM tag_history
            WHERE tag_id = ? AND received_timestamp >= ? AND received_timestamp <= ?
            ORDER BY received_timestamp ASC
            LIMIT ?
            """,
            (rs, i) -> {
                Double num = rs.getObject("numeric_value") == null ? null : rs.getDouble("numeric_value");
                return new HistoryPoint(
                    rs.getTimestamp("received_timestamp").toInstant(),
                    num,
                    rs.getString("text_value"),
                    rs.getString("quality")
                );
            },
            tagId, Timestamp.from(from), Timestamp.from(to), safeLimit
        );
    }

    public List<AggregatedPoint> queryBucketed(UUID tagId, Instant from, Instant to, long bucketSeconds) {
        long safeBucket = Math.max(1L, bucketSeconds);
        return jdbc.query(
            """
            SELECT to_timestamp(floor(extract(epoch from received_timestamp) / ?) * ?) AS bucket,
                   AVG(numeric_value) AS avg_val,
                   MIN(numeric_value) AS min_val,
                   MAX(numeric_value) AS max_val,
                   COUNT(*) AS cnt
            FROM tag_history
            WHERE tag_id = ? AND received_timestamp >= ? AND received_timestamp <= ? AND quality = 'GOOD'
            GROUP BY bucket
            ORDER BY bucket ASC
            """,
            (rs, i) -> new AggregatedPoint(
                rs.getTimestamp("bucket").toInstant(),
                rs.getObject("avg_val") == null ? null : rs.getDouble("avg_val"),
                rs.getObject("min_val") == null ? null : rs.getDouble("min_val"),
                rs.getObject("max_val") == null ? null : rs.getDouble("max_val"),
                rs.getLong("cnt")
            ),
            safeBucket, safeBucket, tagId, Timestamp.from(from), Timestamp.from(to)
        );
    }
}
