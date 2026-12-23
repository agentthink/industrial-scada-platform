package com.industrial.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 不可变审计日志服务：记录配置变更、发布、回滚、驱动启停与报警确认等关键操作。
 */
@Service
public class AuditLogService {
    private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);
    private final JdbcTemplate jdbcTemplate;

    public AuditLogService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
        UUID projectId,
        UUID actorId,
        String actorType,
        String action,
        String resourceType,
        String resourceId,
        String detailJson
    ) {
        String safeJson = (detailJson == null || detailJson.isBlank()) ? "{}" : detailJson;
        try {
            jdbcTemplate.update(
                """
                INSERT INTO audit_log (id, project_id, actor_id, actor_type, action, resource_type, resource_id, detail)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """,
                UUID.randomUUID(),
                projectId,
                actorId,
                actorType == null ? "USER" : actorType,
                action,
                resourceType,
                resourceId,
                safeJson
            );
        } catch (Exception e) {
            log.warn("Failed to persist audit log action={} resourceType={} resourceId={}", action, resourceType, resourceId, e);
        }
    }
}
