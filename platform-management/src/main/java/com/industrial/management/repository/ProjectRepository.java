package com.industrial.management.repository;

import com.industrial.management.model.ManagementModels.ProjectDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ProjectRepository {
    private final JdbcTemplate jdbc;

    private static final RowMapper<ProjectDto> MAPPER = (rs, i) -> new ProjectDto(
        rs.getObject("id", UUID.class),
        rs.getString("project_code"),
        rs.getString("project_name"),
        rs.getString("description"),
        rs.getString("status"),
        rs.getLong("config_version"),
        toInstant(rs.getTimestamp("created_at")),
        toInstant(rs.getTimestamp("updated_at"))
    );

    public ProjectRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ProjectDto> findAll() {
        return jdbc.query("SELECT * FROM sys_project ORDER BY created_at DESC", MAPPER);
    }

    public Optional<ProjectDto> findById(UUID id) {
        return jdbc.query("SELECT * FROM sys_project WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<ProjectDto> findByCode(String code) {
        return jdbc.query("SELECT * FROM sys_project WHERE project_code = ?", MAPPER, code).stream().findFirst();
    }

    public UUID insert(String projectCode, String projectName, String description) {
        UUID id = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO sys_project (id, project_code, project_name, description) VALUES (?, ?, ?, ?)",
            id, projectCode, projectName, description
        );
        return id;
    }

    public long incrementConfigVersion(UUID projectId) {
        Long ver = jdbc.queryForObject(
            "UPDATE sys_project SET config_version = config_version + 1, updated_at = now() WHERE id = ? RETURNING config_version",
            Long.class,
            projectId
        );
        return ver == null ? 1L : ver;
    }

    private static java.time.Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
