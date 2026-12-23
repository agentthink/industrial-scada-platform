package com.industrial.management.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.ValueType;
import com.industrial.management.event.ConfigChangedEvent;
import com.industrial.management.model.ManagementModels.*;
import com.industrial.management.repository.ProjectRepository;
import com.industrial.management.repository.TagRepository;
import com.industrial.management.repository.TopologyRepository;
import com.industrial.security.AuditLogService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 配置校验、不可变版本快照发布、导出与回滚服务。
 */
@Service
public class ConfigVersionService {
    private final ProjectRepository projectRepo;
    private final TopologyRepository topologyRepo;
    private final TagRepository tagRepo;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLog;
    private final ApplicationEventPublisher eventPublisher;

    public ConfigVersionService(
        ProjectRepository projectRepo,
        TopologyRepository topologyRepo,
        TagRepository tagRepo,
        JdbcTemplate jdbc,
        ObjectMapper objectMapper,
        AuditLogService auditLog,
        ApplicationEventPublisher eventPublisher
    ) {
        this.projectRepo = projectRepo;
        this.topologyRepo = topologyRepo;
        this.tagRepo = tagRepo;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.auditLog = auditLog;
        this.eventPublisher = eventPublisher;
    }

    public List<String> validate(UUID projectId) {
        projectRepo.findById(projectId)
            .orElseThrow(() -> new PlatformException("PROJECT_NOT_FOUND", "Project not found: " + projectId));

        List<String> errors = new ArrayList<>();
        Set<UUID> dataSourceIds = topologyRepo.findDataSources(projectId).stream()
            .map(DataSourceDto::id).collect(Collectors.toSet());
        Set<UUID> groupIds = topologyRepo.findGroups(projectId).stream()
            .map(CollectGroupDto::id).collect(Collectors.toSet());
        Map<UUID, TagDefinitionDto> tagsById = tagRepo.findTags(projectId).stream()
            .collect(Collectors.toMap(TagDefinitionDto::id, t -> t));

        for (TagDefinitionDto tag : tagsById.values()) {
            try {
                ValueType.valueOf(tag.valueType());
            } catch (Exception e) {
                errors.add("Tag [" + tag.tagCode() + "] invalid valueType: " + tag.valueType());
            }
        }

        for (TagBindingDto binding : tagRepo.findBindings(projectId)) {
            if (!binding.enabled()) {
                continue;
            }
            if (!tagsById.containsKey(binding.tagId())) {
                errors.add("Binding [" + binding.id() + "] references missing tagId: " + binding.tagId());
            }
            if (!dataSourceIds.contains(binding.dataSourceId())) {
                errors.add("Binding [" + binding.id() + "] references invalid dataSourceId: " + binding.dataSourceId());
            }
            if (binding.groupId() == null || !groupIds.contains(binding.groupId())) {
                errors.add("Binding [" + binding.id() + "] must belong to a valid collect_group");
            }
            if (binding.address() == null || binding.address().isBlank()) {
                errors.add("Binding [" + binding.id() + "] address must not be blank");
            }
        }
        return errors;
    }

    @Transactional
    public ConfigVersionDto publish(UUID projectId, String changeSummary, UUID actorId) {
        List<String> errors = validate(projectId);
        if (!errors.isEmpty()) {
            throw new PlatformException("CONFIG_VALIDATION_FAILED", String.join("; ", errors));
        }

        ProjectSnapshot snapshot = buildSnapshot(projectId);
        long newVersion = projectRepo.incrementConfigVersion(projectId);
        String json = toJson(snapshot);
        String checksum = sha256Hex(json);
        UUID versionId = UUID.randomUUID();

        jdbc.update(
            """
            INSERT INTO project_config_version (id, project_id, version_no, config_json, checksum, change_summary, created_by)
            VALUES (?, ?, ?, ?::jsonb, ?, ?, ?)
            """,
            versionId, projectId, newVersion, json, checksum, changeSummary, actorId
        );

        auditLog.record(projectId, actorId, "USER", "PUBLISH_CONFIG", "PROJECT_CONFIG", versionId.toString(),
            "{\"versionNo\":" + newVersion + "}");

        Set<UUID> dsIds = snapshot.dataSources().stream().map(DataSourceDto::id).collect(Collectors.toSet());
        Set<UUID> groupIds = snapshot.groups().stream().map(CollectGroupDto::id).collect(Collectors.toSet());
        eventPublisher.publishEvent(new ConfigChangedEvent(projectId, newVersion, dsIds, groupIds));

        return new ConfigVersionDto(versionId, projectId, newVersion, checksum, changeSummary, java.time.Instant.now());
    }

    public List<ConfigVersionDto> listVersions(UUID projectId) {
        return jdbc.query(
            "SELECT id, project_id, version_no, checksum, change_summary, created_at FROM project_config_version WHERE project_id = ? ORDER BY version_no DESC",
            (rs, i) -> {
                Timestamp ts = rs.getTimestamp("created_at");
                return new ConfigVersionDto(
                    rs.getObject("id", UUID.class),
                    rs.getObject("project_id", UUID.class),
                    rs.getLong("version_no"),
                    rs.getString("checksum"),
                    rs.getString("change_summary"),
                    ts == null ? null : ts.toInstant()
                );
            },
            projectId
        );
    }

    public ProjectSnapshot buildSnapshot(UUID projectId) {
        ProjectDto project = projectRepo.findById(projectId)
            .orElseThrow(() -> new PlatformException("PROJECT_NOT_FOUND", "Project not found: " + projectId));
        return new ProjectSnapshot(
            "1.0",
            project,
            topologyRepo.findAssets(projectId),
            topologyRepo.findDevices(projectId),
            topologyRepo.findDataSources(projectId),
            topologyRepo.findGroups(projectId),
            tagRepo.findTags(projectId),
            tagRepo.findBindings(projectId)
        );
    }

    @Transactional
    public ConfigVersionDto rollback(UUID projectId, long targetVersionNo, UUID actorId) {
        String snapshotJson = jdbc.query(
            "SELECT config_json::text FROM project_config_version WHERE project_id = ? AND version_no = ?",
            (rs, i) -> rs.getString(1),
            projectId, targetVersionNo
        ).stream().findFirst().orElseThrow(() ->
            new PlatformException("CONFIG_VERSION_NOT_FOUND", "Version not found: " + targetVersionNo)
        );

        ProjectSnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(snapshotJson, ProjectSnapshot.class);
        } catch (Exception e) {
            throw new PlatformException("SNAPSHOT_PARSE_ERROR", "Failed to parse target snapshot", e);
        }

        // 保留 tag_definition 主键行（避免 ON DELETE CASCADE 误删历史时序/告警规则/维保记录），先软停用并解除 asset_id 引用
        jdbc.update("DELETE FROM tag_binding WHERE project_id = ?", projectId);
        jdbc.update("UPDATE tag_definition SET enabled = false, asset_id = NULL, updated_at = now() WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM collect_group WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM data_source WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM device_instance WHERE project_id = ?", projectId);
        jdbc.update("UPDATE asset_node SET parent_id = NULL WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM asset_node WHERE project_id = ?", projectId);

        for (AssetNodeDto asset : sortAssetsTopologically(snapshot.assets())) {
            topologyRepo.insertAsset(asset);
        }
        for (DeviceDto device : snapshot.devices()) {
            topologyRepo.insertDevice(device);
        }
        for (DataSourceDto ds : snapshot.dataSources()) {
            topologyRepo.insertDataSource(ds);
        }
        for (CollectGroupDto group : snapshot.groups()) {
            topologyRepo.insertGroup(group);
        }
        for (TagDefinitionDto tag : snapshot.tags()) {
            tagRepo.upsertTag(tag);
        }
        for (TagBindingDto binding : snapshot.bindings()) {
            tagRepo.upsertEnabledBinding(binding);
        }

        return publish(projectId, "Rollback to version " + targetVersionNo, actorId);
    }

    private static List<AssetNodeDto> sortAssetsTopologically(List<AssetNodeDto> assets) {
        if (assets == null || assets.size() <= 1) {
            return assets == null ? List.of() : assets;
        }
        Map<UUID, AssetNodeDto> byId = new LinkedHashMap<>();
        for (AssetNodeDto asset : assets) {
            byId.put(asset.id(), asset);
        }
        List<AssetNodeDto> ordered = new ArrayList<>(assets.size());
        Set<UUID> visited = new HashSet<>();
        Set<UUID> visiting = new HashSet<>();
        for (AssetNodeDto asset : assets) {
            visitAsset(asset.id(), byId, visited, visiting, ordered);
        }
        return ordered;
    }

    private static void visitAsset(
        UUID id,
        Map<UUID, AssetNodeDto> byId,
        Set<UUID> visited,
        Set<UUID> visiting,
        List<AssetNodeDto> ordered
    ) {
        if (id == null || visited.contains(id) || !visiting.add(id)) {
            return;
        }
        AssetNodeDto node = byId.get(id);
        if (node == null) {
            visiting.remove(id);
            return;
        }
        if (node.parentId() != null && byId.containsKey(node.parentId())) {
            visitAsset(node.parentId(), byId, visited, visiting, ordered);
        }
        visiting.remove(id);
        visited.add(id);
        ordered.add(node);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new PlatformException("JSON_SERIALIZE_ERROR", "Failed to serialize snapshot", e);
        }
    }

    private static String sha256Hex(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
