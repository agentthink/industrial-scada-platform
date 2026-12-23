package com.industrial.web.controller;

import com.industrial.management.importer.StandardTagImporter;
import com.industrial.management.importer.StandardTagImporter.ImportResult;
import com.industrial.management.model.ManagementModels.*;
import com.industrial.management.service.ConfigVersionService;
import com.industrial.management.service.ManagementService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 工程配置管理控制面 REST API。
 */
@RestController
@RequestMapping("/api/v1")
public class ManagementController {
    private final ManagementService managementService;
    private final ConfigVersionService configVersionService;
    private final StandardTagImporter tagImporter;

    public ManagementController(
        ManagementService managementService,
        ConfigVersionService configVersionService,
        StandardTagImporter tagImporter
    ) {
        this.managementService = managementService;
        this.configVersionService = configVersionService;
        this.tagImporter = tagImporter;
    }

    public record CreateProjectRequest(String projectCode, String projectName, String description) {}
    public record PublishRequest(String changeSummary) {}

    @GetMapping("/projects")
    public List<ProjectDto> listProjects() {
        return managementService.listProjects();
    }

    @PostMapping("/projects")
    public Map<String, UUID> createProject(@RequestBody CreateProjectRequest req) {
        return Map.of("id", managementService.createProject(req.projectCode(), req.projectName(), req.description()));
    }

    @GetMapping("/projects/{projectId}/assets")
    public List<AssetNodeDto> listAssets(@PathVariable UUID projectId) {
        return managementService.listAssets(projectId);
    }

    @PostMapping("/projects/{projectId}/assets")
    public Map<String, UUID> createAsset(@PathVariable UUID projectId, @RequestBody AssetNodeDto dto) {
        return Map.of("id", managementService.createAsset(new AssetNodeDto(
            dto.id(), projectId, dto.parentId(), dto.assetCode(), dto.assetName(),
            dto.assetType(), dto.sortNo(), dto.metadataJson()
        )));
    }

    @GetMapping("/projects/{projectId}/devices")
    public List<DeviceDto> listDevices(@PathVariable UUID projectId) {
        return managementService.listDevices(projectId);
    }

    @PostMapping("/projects/{projectId}/devices")
    public Map<String, UUID> createDevice(@PathVariable UUID projectId, @RequestBody DeviceDto dto) {
        return Map.of("id", managementService.createDevice(new DeviceDto(
            dto.id(), projectId, dto.assetId(), dto.deviceCode(), dto.deviceName(),
            dto.vendor(), dto.model(), dto.deviceType(), dto.enabled(), dto.metadataJson()
        )));
    }

    @GetMapping("/projects/{projectId}/datasources")
    public List<DataSourceDto> listDataSources(@PathVariable UUID projectId) {
        return managementService.listDataSourcesMasked(projectId);
    }

    @PostMapping("/projects/{projectId}/datasources")
    public Map<String, UUID> createDataSource(@PathVariable UUID projectId, @RequestBody DataSourceDto dto) {
        return Map.of("id", managementService.createDataSource(new DataSourceDto(
            dto.id(), projectId, dto.deviceId(), dto.sourceCode(), dto.sourceName(),
            dto.protocolCode(), dto.driverId(), dto.connectionConfigJson(),
            dto.connectTimeoutMs(), dto.readTimeoutMs(), dto.enabled()
        )));
    }

    @GetMapping("/projects/{projectId}/groups")
    public List<CollectGroupDto> listGroups(@PathVariable UUID projectId) {
        return managementService.listGroups(projectId);
    }

    @PostMapping("/projects/{projectId}/groups")
    public Map<String, UUID> createGroup(@PathVariable UUID projectId, @RequestBody CollectGroupDto dto) {
        return Map.of("id", managementService.createGroup(new CollectGroupDto(
            dto.id(), projectId, dto.dataSourceId(), dto.groupCode(), dto.groupName(),
            dto.scanIntervalMs(), dto.readTimeoutMs(), dto.maxBatchSize(), dto.enabled()
        )));
    }

    @GetMapping("/projects/{projectId}/tags")
    public List<TagDefinitionDto> listTags(@PathVariable UUID projectId) {
        return managementService.listTags(projectId);
    }

    @PostMapping("/projects/{projectId}/tags")
    public Map<String, UUID> upsertTag(@PathVariable UUID projectId, @RequestBody TagDefinitionDto dto) {
        return Map.of("id", managementService.upsertTag(new TagDefinitionDto(
            dto.id(), projectId, dto.assetId(), dto.tagCode(), dto.tagName(), dto.description(),
            dto.tagSourceType(), dto.valueType(), dto.unit(), dto.semanticTagsJson(), dto.metadataJson(),
            dto.historyEnabled(), dto.alarmEnabled(), dto.enabled()
        )));
    }

    @GetMapping("/projects/{projectId}/tags/import/template")
    public void downloadImportTemplate(@PathVariable UUID projectId, HttpServletResponse response) throws IOException {
        String fileName = URLEncoder.encode("standard-tag-import-template.xlsx", StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + fileName);
        tagImporter.generateTemplate(response.getOutputStream());
    }

    @PostMapping("/projects/{projectId}/tags/import")
    public ImportResult importTags(
        @PathVariable UUID projectId,
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "dryRun", defaultValue = "false") boolean dryRun
    ) throws IOException {
        if (file == null || file.isEmpty()) {
            return new ImportResult(dryRun, 0, 0, List.of("上传的 Excel 文件不能为空"));
        }
        try (InputStream in = file.getInputStream()) {
            return tagImporter.importExcel(projectId, in, dryRun);
        }
    }

    @GetMapping("/projects/{projectId}/bindings")
    public List<TagBindingDto> listBindings(@PathVariable UUID projectId) {
        return managementService.listBindings(projectId);
    }

    @PostMapping("/projects/{projectId}/bindings")
    public Map<String, UUID> upsertBinding(@PathVariable UUID projectId, @RequestBody TagBindingDto dto) {
        return Map.of("id", managementService.upsertBinding(new TagBindingDto(
            dto.id(), projectId, dto.tagId(), dto.dataSourceId(), dto.groupId(),
            dto.address(), dto.addressConfigJson(), dto.accessMode(), dto.rawType(),
            dto.scale(), dto.offsetValue(), dto.enabled()
        )));
    }

    @PostMapping("/projects/{projectId}/config/validate")
    public Map<String, Object> validate(@PathVariable UUID projectId) {
        List<String> errors = configVersionService.validate(projectId);
        return Map.of("valid", errors.isEmpty(), "errors", errors);
    }

    @PostMapping("/projects/{projectId}/config/publish")
    public ConfigVersionDto publish(@PathVariable UUID projectId, @RequestBody(required = false) PublishRequest req) {
        String summary = req == null ? "Manual publish" : req.changeSummary();
        return configVersionService.publish(projectId, summary, null);
    }

    @GetMapping("/projects/{projectId}/config/versions")
    public List<ConfigVersionDto> listVersions(@PathVariable UUID projectId) {
        return configVersionService.listVersions(projectId);
    }

    @PostMapping("/projects/{projectId}/config/versions/{versionNo}/rollback")
    public ConfigVersionDto rollback(@PathVariable UUID projectId, @PathVariable long versionNo) {
        return configVersionService.rollback(projectId, versionNo, null);
    }

    @GetMapping("/projects/{projectId}/config/export")
    public ProjectSnapshot exportSnapshot(@PathVariable UUID projectId) {
        return configVersionService.buildSnapshot(projectId);
    }
}
