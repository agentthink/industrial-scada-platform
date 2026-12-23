package com.industrial.management.repository;

import com.industrial.management.model.ManagementModels.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 资产树、设备、数据源与采集调度组仓储。
 */
@Repository
public class TopologyRepository {
    private final JdbcTemplate jdbc;

    private static final RowMapper<AssetNodeDto> ASSET_MAPPER = (rs, i) -> new AssetNodeDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("parent_id", UUID.class),
        rs.getString("asset_code"),
        rs.getString("asset_name"),
        rs.getString("asset_type"),
        rs.getInt("sort_no"),
        rs.getString("metadata")
    );

    private static final RowMapper<DeviceDto> DEVICE_MAPPER = (rs, i) -> new DeviceDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("asset_id", UUID.class),
        rs.getString("device_code"),
        rs.getString("device_name"),
        rs.getString("vendor"),
        rs.getString("model"),
        rs.getString("device_type"),
        rs.getBoolean("enabled"),
        rs.getString("metadata")
    );

    private static final RowMapper<DataSourceDto> DS_MAPPER = (rs, i) -> new DataSourceDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("device_id", UUID.class),
        rs.getString("source_code"),
        rs.getString("source_name"),
        rs.getString("protocol_code"),
        rs.getString("driver_id"),
        rs.getString("connection_config"),
        rs.getInt("connect_timeout_ms"),
        rs.getInt("read_timeout_ms"),
        rs.getBoolean("enabled")
    );

    private static final RowMapper<CollectGroupDto> GROUP_MAPPER = (rs, i) -> new CollectGroupDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("data_source_id", UUID.class),
        rs.getString("group_code"),
        rs.getString("group_name"),
        rs.getInt("scan_interval_ms"),
        rs.getInt("read_timeout_ms"),
        rs.getInt("max_batch_size"),
        rs.getBoolean("enabled")
    );

    public TopologyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<AssetNodeDto> findAssets(UUID projectId) {
        return jdbc.query("SELECT * FROM asset_node WHERE project_id = ? ORDER BY sort_no, asset_code", ASSET_MAPPER, projectId);
    }

    public Optional<AssetNodeDto> findAssetByCode(UUID projectId, String assetCode) {
        return jdbc.query("SELECT * FROM asset_node WHERE project_id = ? AND asset_code = ?", ASSET_MAPPER, projectId, assetCode)
            .stream().findFirst();
    }

    public UUID insertAsset(AssetNodeDto dto) {
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO asset_node (id, project_id, parent_id, asset_code, asset_name, asset_type, sort_no, metadata)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """,
            id, dto.projectId(), dto.parentId(), dto.assetCode(), dto.assetName(),
            dto.assetType() == null ? "GROUP" : dto.assetType(), dto.sortNo(), safeJson(dto.metadataJson(), "{}")
        );
        return id;
    }

    public List<DeviceDto> findDevices(UUID projectId) {
        return jdbc.query("SELECT * FROM device_instance WHERE project_id = ? ORDER BY device_code", DEVICE_MAPPER, projectId);
    }

    public UUID insertDevice(DeviceDto dto) {
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO device_instance (id, project_id, asset_id, device_code, device_name, vendor, model, device_type, enabled, metadata)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """,
            id, dto.projectId(), dto.assetId(), dto.deviceCode(), dto.deviceName(),
            dto.vendor(), dto.model(), dto.deviceType(), dto.enabled(), safeJson(dto.metadataJson(), "{}")
        );
        return id;
    }

    public List<DataSourceDto> findDataSources(UUID projectId) {
        return jdbc.query("SELECT * FROM data_source WHERE project_id = ? ORDER BY source_code", DS_MAPPER, projectId);
    }

    public Optional<DataSourceDto> findDataSourceByCode(UUID projectId, String sourceCode) {
        return jdbc.query("SELECT * FROM data_source WHERE project_id = ? AND source_code = ?", DS_MAPPER, projectId, sourceCode)
            .stream().findFirst();
    }

    public UUID insertDataSource(DataSourceDto dto) {
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO data_source (id, project_id, device_id, source_code, source_name, protocol_code, driver_id, connection_config, connect_timeout_ms, read_timeout_ms, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
            """,
            id, dto.projectId(), dto.deviceId(), dto.sourceCode(), dto.sourceName(), dto.protocolCode(),
            dto.driverId(), safeJson(dto.connectionConfigJson(), "{}"),
            dto.connectTimeoutMs() <= 0 ? 5000 : dto.connectTimeoutMs(),
            dto.readTimeoutMs() <= 0 ? 3000 : dto.readTimeoutMs(),
            dto.enabled()
        );
        return id;
    }

    public List<CollectGroupDto> findGroups(UUID projectId) {
        return jdbc.query("SELECT * FROM collect_group WHERE project_id = ? ORDER BY group_code", GROUP_MAPPER, projectId);
    }

    public Optional<CollectGroupDto> findGroupByCode(UUID dataSourceId, String groupCode) {
        return jdbc.query("SELECT * FROM collect_group WHERE data_source_id = ? AND group_code = ?", GROUP_MAPPER, dataSourceId, groupCode)
            .stream().findFirst();
    }

    public UUID insertGroup(CollectGroupDto dto) {
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO collect_group (id, project_id, data_source_id, group_code, group_name, scan_interval_ms, read_timeout_ms, max_batch_size, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            id, dto.projectId(), dto.dataSourceId(), dto.groupCode(), dto.groupName(),
            Math.max(50, dto.scanIntervalMs()),
            dto.readTimeoutMs() <= 0 ? 3000 : dto.readTimeoutMs(),
            dto.maxBatchSize() <= 0 ? 500 : dto.maxBatchSize(),
            dto.enabled()
        );
        return id;
    }

    private static String safeJson(String raw, String fallback) {
        return (raw == null || raw.isBlank()) ? fallback : raw;
    }
}
