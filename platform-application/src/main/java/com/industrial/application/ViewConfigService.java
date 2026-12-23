package com.industrial.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.exception.PlatformException;
import com.industrial.security.AuditLogService;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.util.*;

/**
 * 组态视图配置服务：执行 JSON Schema (Draft 2020-12) 结构校验与 Tag 归属语义校验。
 */
@Service
public class ViewConfigService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLog;
    private final JsonSchema schema;

    public record ViewSummary(UUID id, UUID projectId, String viewId, String viewName, String route, String configJson) {}

    public ViewConfigService(JdbcTemplate jdbc, ObjectMapper objectMapper, AuditLogService auditLog) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.auditLog = auditLog;
        this.schema = loadSchema();
    }

    private JsonSchema loadSchema() {
        try (InputStream is = new ClassPathResource("schemas/industrial-view-1.0.schema.json").getInputStream()) {
            JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
            return factory.getSchema(is);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load industrial-view-1.0.schema.json", e);
        }
    }

    public List<String> validate(String configJson) {
        JsonNode root;
        try {
            root = objectMapper.readTree(configJson);
        } catch (Exception e) {
            return List.of("Invalid JSON syntax: " + e.getMessage());
        }

        Set<ValidationMessage> schemaErrors = schema.validate(root);
        if (!schemaErrors.isEmpty()) {
            return schemaErrors.stream().map(ValidationMessage::getMessage).toList();
        }

        List<String> semanticErrors = new ArrayList<>();
        UUID projectId;
        try {
            projectId = UUID.fromString(root.path("projectId").asText());
        } catch (Exception e) {
            return List.of("projectId must be a valid UUID");
        }

        Set<String> validTagIds = new HashSet<>(jdbc.queryForList(
            "SELECT id::text FROM tag_definition WHERE project_id = ?",
            String.class,
            projectId
        ));

        for (JsonNode comp : root.path("view").path("components")) {
            JsonNode bindings = comp.path("bindings");
            String compId = comp.path("id").asText();
            if (bindings.has("value") && bindings.path("value").has("tagId")) {
                String tagId = bindings.path("value").path("tagId").asText();
                if (!validTagIds.contains(tagId)) {
                    semanticErrors.add("Component [" + compId + "] references unknown tagId: " + tagId);
                }
            }
            if (bindings.has("series") && bindings.path("series").isArray()) {
                for (JsonNode s : bindings.path("series")) {
                    String tagId = s.path("tagId").asText("");
                    if (!tagId.isEmpty() && !validTagIds.contains(tagId)) {
                        semanticErrors.add("Component [" + compId + "] series references unknown tagId: " + tagId);
                    }
                }
            }
        }
        return semanticErrors;
    }

    @Transactional
    public UUID saveOrUpdate(String configJson, UUID actorId) {
        List<String> errors = validate(configJson);
        if (!errors.isEmpty()) {
            throw new PlatformException("VIEW_VALIDATION_FAILED", String.join("; ", errors));
        }
        try {
            JsonNode root = objectMapper.readTree(configJson);
            UUID projectId = UUID.fromString(root.path("projectId").asText());
            JsonNode view = root.path("view");
            String viewId = view.path("viewId").asText();
            String viewName = view.path("name").asText();
            String route = view.path("route").asText(null);

            UUID id = jdbc.queryForObject(
                """
                INSERT INTO view_config (id, project_id, view_id, view_name, route, schema_version, config_json)
                VALUES (?, ?, ?, ?, ?, '1.0', ?::jsonb)
                ON CONFLICT (project_id, view_id) DO UPDATE SET
                    view_name = EXCLUDED.view_name,
                    route = EXCLUDED.route,
                    config_json = EXCLUDED.config_json,
                    updated_at = now()
                RETURNING id
                """,
                UUID.class,
                UUID.randomUUID(), projectId, viewId, viewName, route, configJson
            );
            auditLog.record(projectId, actorId, "USER", "SAVE_VIEW", "VIEW_CONFIG", viewId, null);
            return id;
        } catch (PlatformException pe) {
            throw pe;
        } catch (Exception e) {
            throw new PlatformException("VIEW_SAVE_ERROR", e.getMessage(), e);
        }
    }

    public List<ViewSummary> listViews(UUID projectId) {
        return jdbc.query(
            "SELECT id, project_id, view_id, view_name, route, config_json::text FROM view_config WHERE project_id = ? AND enabled = true ORDER BY view_id",
            (rs, i) -> new ViewSummary(
                rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class),
                rs.getString("view_id"),
                rs.getString("view_name"),
                rs.getString("route"),
                rs.getString("config_json")
            ),
            projectId
        );
    }
}
