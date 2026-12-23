package com.industrial.management.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.exception.PlatformException;
import com.industrial.management.model.ManagementModels.*;
import com.industrial.management.repository.ProjectRepository;
import com.industrial.management.repository.TagRepository;
import com.industrial.management.repository.TopologyRepository;
import com.industrial.security.AuditLogService;
import com.industrial.security.CredentialCryptoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * 工程建模核心管理服务：负责项目、资产树、设备、数据源（含凭证加密脱敏）、采集组、Tag 与 Binding。
 */
@Service
public class ManagementService {
    private static final Set<String> SENSITIVE_KEYS = Set.of(
        "password", "secret", "token", "privatekey", "apikey", "accesskey"
    );

    private final ProjectRepository projectRepo;
    private final TopologyRepository topologyRepo;
    private final TagRepository tagRepo;
    private final CredentialCryptoService crypto;
    private final AuditLogService auditLog;
    private final ObjectMapper objectMapper;

    public ManagementService(
        ProjectRepository projectRepo,
        TopologyRepository topologyRepo,
        TagRepository tagRepo,
        CredentialCryptoService crypto,
        AuditLogService auditLog,
        ObjectMapper objectMapper
    ) {
        this.projectRepo = projectRepo;
        this.topologyRepo = topologyRepo;
        this.tagRepo = tagRepo;
        this.crypto = crypto;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
    }

    public List<ProjectDto> listProjects() {
        return projectRepo.findAll();
    }

    public ProjectDto getProject(UUID projectId) {
        return projectRepo.findById(projectId)
            .orElseThrow(() -> new PlatformException("PROJECT_NOT_FOUND", "Project not found: " + projectId));
    }

    @Transactional
    public UUID createProject(String projectCode, String projectName, String description) {
        if (projectRepo.findByCode(projectCode).isPresent()) {
            throw new PlatformException("PROJECT_CODE_EXISTS", "Project code already exists: " + projectCode);
        }
        UUID id = projectRepo.insert(projectCode, projectName, description);
        auditLog.record(id, null, "USER", "CREATE_PROJECT", "PROJECT", id.toString(), null);
        return id;
    }

    public List<AssetNodeDto> listAssets(UUID projectId) {
        return topologyRepo.findAssets(projectId);
    }

    @Transactional
    public UUID createAsset(AssetNodeDto dto) {
        UUID id = topologyRepo.insertAsset(dto);
        auditLog.record(dto.projectId(), null, "USER", "CREATE_ASSET", "ASSET", id.toString(), null);
        return id;
    }

    public List<DeviceDto> listDevices(UUID projectId) {
        return topologyRepo.findDevices(projectId);
    }

    @Transactional
    public UUID createDevice(DeviceDto dto) {
        UUID id = topologyRepo.insertDevice(dto);
        auditLog.record(dto.projectId(), null, "USER", "CREATE_DEVICE", "DEVICE", id.toString(), null);
        return id;
    }

    public List<DataSourceDto> listDataSourcesMasked(UUID projectId) {
        return topologyRepo.findDataSources(projectId).stream()
            .map(this::maskDataSourceSecrets)
            .toList();
    }

    @Transactional
    public UUID createDataSource(DataSourceDto dto) {
        String encryptedConfig = transformConnectionSecrets(dto.connectionConfigJson(), true, false);
        DataSourceDto toSave = new DataSourceDto(
            dto.id(), dto.projectId(), dto.deviceId(), dto.sourceCode(), dto.sourceName(),
            dto.protocolCode(), dto.driverId(), encryptedConfig,
            dto.connectTimeoutMs(), dto.readTimeoutMs(), dto.enabled()
        );
        UUID id = topologyRepo.insertDataSource(toSave);
        auditLog.record(dto.projectId(), null, "USER", "CREATE_DATASOURCE", "DATA_SOURCE", id.toString(), null);
        return id;
    }

    public List<CollectGroupDto> listGroups(UUID projectId) {
        return topologyRepo.findGroups(projectId);
    }

    @Transactional
    public UUID createGroup(CollectGroupDto dto) {
        UUID id = topologyRepo.insertGroup(dto);
        auditLog.record(dto.projectId(), null, "USER", "CREATE_GROUP", "GROUP", id.toString(), null);
        return id;
    }

    public List<TagDefinitionDto> listTags(UUID projectId) {
        return tagRepo.findTags(projectId);
    }

    @Transactional
    public UUID upsertTag(TagDefinitionDto dto) {
        UUID id = tagRepo.upsertTag(dto);
        auditLog.record(dto.projectId(), null, "USER", "UPSERT_TAG", "TAG", id.toString(), null);
        return id;
    }

    public List<TagBindingDto> listBindings(UUID projectId) {
        return tagRepo.findBindings(projectId);
    }

    @Transactional
    public UUID upsertBinding(TagBindingDto dto) {
        UUID id = tagRepo.upsertEnabledBinding(dto);
        auditLog.record(dto.projectId(), null, "USER", "UPSERT_BINDING", "BINDING", id.toString(), null);
        return id;
    }

    private DataSourceDto maskDataSourceSecrets(DataSourceDto ds) {
        String masked = transformConnectionSecrets(ds.connectionConfigJson(), false, true);
        return new DataSourceDto(
            ds.id(), ds.projectId(), ds.deviceId(), ds.sourceCode(), ds.sourceName(),
            ds.protocolCode(), ds.driverId(), masked,
            ds.connectTimeoutMs(), ds.readTimeoutMs(), ds.enabled()
        );
    }

    private String transformConnectionSecrets(String json, boolean encrypt, boolean mask) {
        if (json == null || json.isBlank()) {
            return "{}";
        }
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            if (!(parsed instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("Connection config must be a JSON object");
            }
            Object transformed = transformNode(parsed, encrypt, mask);
            return objectMapper.writeValueAsString(transformed);
        } catch (Exception e) {
            if (encrypt) {
                throw new PlatformException("INVALID_DATASOURCE_CONFIG", "Invalid connectionConfigJson", e);
            }
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Object transformNode(Object node, boolean encrypt, boolean mask) {
        if (node instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object val = entry.getValue();
                if (SENSITIVE_KEYS.contains(key.toLowerCase(Locale.ROOT)) && val instanceof String strVal && !strVal.isBlank()) {
                    if (mask) {
                        copy.put(key, "******");
                    } else if (encrypt) {
                        copy.put(key, crypto.encrypt(strVal));
                    } else {
                        copy.put(key, strVal);
                    }
                } else {
                    copy.put(key, transformNode(val, encrypt, mask));
                }
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(transformNode(item, encrypt, mask));
            }
            return copy;
        }
        return node;
    }
}
