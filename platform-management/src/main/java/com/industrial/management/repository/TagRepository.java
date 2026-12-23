package com.industrial.management.repository;

import com.industrial.management.model.ManagementModels.TagBindingDto;
import com.industrial.management.model.ManagementModels.TagDefinitionDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tag 定义与物理地址 Binding 仓储。
 */
@Repository
public class TagRepository {
    private final JdbcTemplate jdbc;

    private static final RowMapper<TagDefinitionDto> TAG_MAPPER = (rs, i) -> new TagDefinitionDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("asset_id", UUID.class),
        rs.getString("tag_code"),
        rs.getString("tag_name"),
        rs.getString("description"),
        rs.getString("tag_source_type"),
        rs.getString("value_type"),
        rs.getString("unit"),
        rs.getString("semantic_tags"),
        rs.getString("metadata"),
        rs.getBoolean("history_enabled"),
        rs.getBoolean("alarm_enabled"),
        rs.getBoolean("enabled")
    );

    private static final RowMapper<TagBindingDto> BINDING_MAPPER = (rs, i) -> new TagBindingDto(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("tag_id", UUID.class),
        rs.getObject("data_source_id", UUID.class),
        rs.getObject("group_id", UUID.class),
        rs.getString("address"),
        rs.getString("address_config"),
        rs.getString("access_mode"),
        rs.getString("raw_type"),
        rs.getBigDecimal("scale"),
        rs.getBigDecimal("offset_value"),
        rs.getBoolean("enabled")
    );

    public TagRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TagDefinitionDto> findTags(UUID projectId) {
        return jdbc.query("SELECT * FROM tag_definition WHERE project_id = ? ORDER BY tag_code", TAG_MAPPER, projectId);
    }

    public Optional<TagDefinitionDto> findTagByCode(UUID projectId, String tagCode) {
        return jdbc.query("SELECT * FROM tag_definition WHERE project_id = ? AND tag_code = ?", TAG_MAPPER, projectId, tagCode)
            .stream().findFirst();
    }

    public UUID upsertTag(TagDefinitionDto dto) {
        Optional<TagDefinitionDto> existing = findTagByCode(dto.projectId(), dto.tagCode());
        if (existing.isPresent()) {
            UUID id = existing.get().id();
            jdbc.update(
                """
                UPDATE tag_definition
                SET asset_id = ?, tag_name = ?, description = ?, tag_source_type = ?, value_type = ?,
                    unit = ?, semantic_tags = ?::jsonb, metadata = ?::jsonb,
                    history_enabled = ?, alarm_enabled = ?, enabled = ?, updated_at = now()
                WHERE id = ?
                """,
                dto.assetId(), dto.tagName(), dto.description(),
                dto.tagSourceType() == null ? "DEVICE" : dto.tagSourceType(),
                dto.valueType(), dto.unit(),
                safeJson(dto.semanticTagsJson(), "[]"), safeJson(dto.metadataJson(), "{}"),
                dto.historyEnabled(), dto.alarmEnabled(), dto.enabled(), id
            );
            return id;
        }
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO tag_definition (id, project_id, asset_id, tag_code, tag_name, description, tag_source_type, value_type, unit, semantic_tags, metadata, history_enabled, alarm_enabled, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)
            """,
            id, dto.projectId(), dto.assetId(), dto.tagCode(), dto.tagName(), dto.description(),
            dto.tagSourceType() == null ? "DEVICE" : dto.tagSourceType(),
            dto.valueType(), dto.unit(),
            safeJson(dto.semanticTagsJson(), "[]"), safeJson(dto.metadataJson(), "{}"),
            dto.historyEnabled(), dto.alarmEnabled(), dto.enabled()
        );
        return id;
    }

    public List<TagBindingDto> findBindings(UUID projectId) {
        return jdbc.query("SELECT * FROM tag_binding WHERE project_id = ?", BINDING_MAPPER, projectId);
    }

    public UUID upsertEnabledBinding(TagBindingDto dto) {
        if (dto.enabled()) {
            jdbc.update("UPDATE tag_binding SET enabled = false, updated_at = now() WHERE tag_id = ? AND enabled = true", dto.tagId());
        }
        UUID id = dto.id() != null ? dto.id() : UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO tag_binding (id, project_id, tag_id, data_source_id, group_id, address, address_config, access_mode, raw_type, scale, offset_value, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
            """,
            id, dto.projectId(), dto.tagId(), dto.dataSourceId(), dto.groupId(), dto.address(),
            safeJson(dto.addressConfigJson(), "{}"),
            dto.accessMode() == null ? "READ" : dto.accessMode(),
            dto.rawType(),
            dto.scale() == null ? BigDecimal.ONE : dto.scale(),
            dto.offsetValue() == null ? BigDecimal.ZERO : dto.offsetValue(),
            dto.enabled()
        );
        return id;
    }

    private static String safeJson(String raw, String fallback) {
        return (raw == null || raw.isBlank()) ? fallback : raw;
    }
}
