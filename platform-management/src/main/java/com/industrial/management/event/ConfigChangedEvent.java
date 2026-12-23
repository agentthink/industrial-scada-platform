package com.industrial.management.event;

import java.util.Set;
import java.util.UUID;

/**
 * 配置发布或回滚成功后发布的内部事件，驱动采集调度器按 DataSource/Group 粒度局部热重载。
 */
public record ConfigChangedEvent(
    UUID projectId,
    long versionNo,
    Set<UUID> affectedDataSourceIds,
    Set<UUID> affectedGroupIds
) {}
