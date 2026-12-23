package com.industrial.bootstrap.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.collector.GroupScheduler;
import com.industrial.collector.GroupScheduler.GroupTaskConfig;
import com.industrial.collector.GroupScheduler.ScheduledBinding;
import com.industrial.common.model.ValueType;
import com.industrial.connection.ConnectionManager;
import com.industrial.connection.DriverRegistry;
import com.industrial.driver.api.DriverConfig;
import com.industrial.driver.modbus.ModbusTcpDriver;
import com.industrial.driver.s7.SiemensS7Driver;
import com.industrial.management.event.ConfigChangedEvent;
import com.industrial.management.model.ManagementModels.*;
import com.industrial.management.repository.ProjectRepository;
import com.industrial.management.repository.TagRepository;
import com.industrial.management.repository.TopologyRepository;
import com.industrial.security.CredentialCryptoService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 装配协议驱动注册、启动加载与基于 ConfigChangedEvent 的局部热重载。
 */
@Configuration
public class CollectorBootstrapConfig {
    private static final Logger log = LoggerFactory.getLogger(CollectorBootstrapConfig.class);

    private final DriverRegistry driverRegistry;
    private final ConnectionManager connectionManager;
    private final GroupScheduler groupScheduler;
    private final ProjectRepository projectRepo;
    private final TopologyRepository topologyRepo;
    private final TagRepository tagRepo;
    private final CredentialCryptoService crypto;
    private final ObjectMapper objectMapper;

    public CollectorBootstrapConfig(
        DriverRegistry driverRegistry,
        ConnectionManager connectionManager,
        GroupScheduler groupScheduler,
        ProjectRepository projectRepo,
        TopologyRepository topologyRepo,
        TagRepository tagRepo,
        CredentialCryptoService crypto,
        ObjectMapper objectMapper
    ) {
        this.driverRegistry = driverRegistry;
        this.connectionManager = connectionManager;
        this.groupScheduler = groupScheduler;
        this.projectRepo = projectRepo;
        this.topologyRepo = topologyRepo;
        this.tagRepo = tagRepo;
        this.crypto = crypto;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initDriversAndLoadActiveProjects() {
        driverRegistry.register(ModbusTcpDriver.DRIVER_ID, ModbusTcpDriver::new);
        driverRegistry.register(SiemensS7Driver.DRIVER_ID, SiemensS7Driver::new);
        log.info("Registered protocol drivers: {}", driverRegistry.registeredDriverIds());

        for (ProjectDto project : projectRepo.findAll()) {
            if ("ACTIVE".equalsIgnoreCase(project.status())) {
                reloadProject(project.id(), null, null);
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onConfigChanged(ConfigChangedEvent event) {
        log.info("Received ConfigChangedEvent for project={} version={}", event.projectId(), event.versionNo());
        reloadProject(event.projectId(), event.affectedDataSourceIds(), event.affectedGroupIds());
    }

    private void reloadProject(UUID projectId, Set<UUID> filterDs, Set<UUID> filterGroups) {
        List<DataSourceDto> dataSources = topologyRepo.findDataSources(projectId);
        for (DataSourceDto ds : dataSources) {
            if (filterDs != null && !filterDs.isEmpty() && !filterDs.contains(ds.id())) {
                continue;
            }
            if (!ds.enabled()) {
                connectionManager.remove(ds.id().toString());
                continue;
            }
            Map<String, Object> props = decryptProperties(ds.connectionConfigJson());
            DriverConfig driverConfig = new DriverConfig(
                ds.id().toString(),
                props,
                Duration.ofMillis(ds.connectTimeoutMs()),
                Duration.ofMillis(ds.readTimeoutMs())
            );
            connectionManager.registerOrReload(ds.driverId(), driverConfig);
        }

        Map<UUID, TagDefinitionDto> tagsById = tagRepo.findTags(projectId).stream()
            .filter(TagDefinitionDto::enabled)
            .collect(Collectors.toMap(TagDefinitionDto::id, t -> t));

        Map<UUID, List<TagBindingDto>> bindingsByGroup = tagRepo.findBindings(projectId).stream()
            .filter(b -> b.enabled() && b.groupId() != null)
            .collect(Collectors.groupingBy(TagBindingDto::groupId));

        for (CollectGroupDto group : topologyRepo.findGroups(projectId)) {
            if (filterGroups != null && !filterGroups.isEmpty() && !filterGroups.contains(group.id())) {
                continue;
            }
            if (!group.enabled()) {
                groupScheduler.stopGroup(group.id().toString());
                continue;
            }
            List<ScheduledBinding> scheduled = new ArrayList<>();
            for (TagBindingDto b : bindingsByGroup.getOrDefault(group.id(), List.of())) {
                TagDefinitionDto tag = tagsById.get(b.tagId());
                if (tag != null) {
                    try {
                        scheduled.add(new ScheduledBinding(
                            b.id().toString(),
                            tag.id().toString(),
                            b.address(),
                            ValueType.valueOf(tag.valueType()),
                            b.scale(),
                            b.offsetValue()
                        ));
                    } catch (Exception ex) {
                        log.warn("Skipping binding={} due to invalid valueType={}: {}", b.id(), tag.valueType(), ex.getMessage());
                    }
                }
            }
            groupScheduler.scheduleOrReplace(new GroupTaskConfig(
                projectId.toString(),
                group.dataSourceId().toString(),
                group.id().toString(),
                group.scanIntervalMs(),
                group.maxBatchSize(),
                scheduled
            ));
        }
    }

    private Map<String, Object> decryptProperties(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<>() {});
            Map<String, Object> decrypted = new HashMap<>(map.size());
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (entry.getValue() instanceof String s && crypto.isEncrypted(s)) {
                    decrypted.put(entry.getKey(), crypto.decrypt(s));
                } else {
                    decrypted.put(entry.getKey(), entry.getValue());
                }
            }
            return decrypted;
        } catch (Exception e) {
            log.warn("Failed to parse or decrypt DataSource connection_config: {}", e.getMessage());
            return Map.of();
        }
    }
}
