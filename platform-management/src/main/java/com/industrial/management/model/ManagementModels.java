package com.industrial.management.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 管理控制面核心领域 DTO（与数据库核心表一一对应，行业无关）。
 */
public final class ManagementModels {
    private ManagementModels() {}

    public record ProjectDto(
        UUID id,
        String projectCode,
        String projectName,
        String description,
        String status,
        long configVersion,
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record AssetNodeDto(
        UUID id,
        UUID projectId,
        UUID parentId,
        String assetCode,
        String assetName,
        String assetType,
        int sortNo,
        String metadataJson
    ) {}

    public record DeviceDto(
        UUID id,
        UUID projectId,
        UUID assetId,
        String deviceCode,
        String deviceName,
        String vendor,
        String model,
        String deviceType,
        boolean enabled,
        String metadataJson
    ) {}

    public record DataSourceDto(
        UUID id,
        UUID projectId,
        UUID deviceId,
        String sourceCode,
        String sourceName,
        String protocolCode,
        String driverId,
        String connectionConfigJson,
        int connectTimeoutMs,
        int readTimeoutMs,
        boolean enabled
    ) {}

    public record CollectGroupDto(
        UUID id,
        UUID projectId,
        UUID dataSourceId,
        String groupCode,
        String groupName,
        int scanIntervalMs,
        int readTimeoutMs,
        int maxBatchSize,
        boolean enabled
    ) {}

    public record TagDefinitionDto(
        UUID id,
        UUID projectId,
        UUID assetId,
        String tagCode,
        String tagName,
        String description,
        String tagSourceType,
        String valueType,
        String unit,
        String semanticTagsJson,
        String metadataJson,
        boolean historyEnabled,
        boolean alarmEnabled,
        boolean enabled
    ) {}

    public record TagBindingDto(
        UUID id,
        UUID projectId,
        UUID tagId,
        UUID dataSourceId,
        UUID groupId,
        String address,
        String addressConfigJson,
        String accessMode,
        String rawType,
        BigDecimal scale,
        BigDecimal offsetValue,
        boolean enabled
    ) {}

    public record ProjectSnapshot(
        String schemaVersion,
        ProjectDto project,
        List<AssetNodeDto> assets,
        List<DeviceDto> devices,
        List<DataSourceDto> dataSources,
        List<CollectGroupDto> groups,
        List<TagDefinitionDto> tags,
        List<TagBindingDto> bindings
    ) {}

    public record ConfigVersionDto(
        UUID id,
        UUID projectId,
        long versionNo,
        String checksum,
        String changeSummary,
        Instant createdAt
    ) {}
}
