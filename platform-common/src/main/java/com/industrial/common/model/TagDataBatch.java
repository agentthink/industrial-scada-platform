package com.industrial.common.model;

import java.time.Instant;
import java.util.List;

/**
 * 内部数据管线传递的批次数据契约。
 */
public record TagDataBatch(
    String projectId,
    String dataSourceId,
    String groupId,
    Instant batchTimestamp,
    List<TagValue> values
) {}
