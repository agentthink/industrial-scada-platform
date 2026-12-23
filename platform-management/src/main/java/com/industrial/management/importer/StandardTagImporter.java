package com.industrial.management.importer;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.read.listener.ReadListener;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.ValueType;
import com.industrial.management.model.ManagementModels.*;
import com.industrial.management.repository.ProjectRepository;
import com.industrial.management.repository.TagRepository;
import com.industrial.management.repository.TopologyRepository;
import com.industrial.security.AuditLogService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.util.*;

/**
 * 标准扁平化 Excel/CSV 批量导入器与模板生成器。
 */
@Service
public class StandardTagImporter {
    private final ProjectRepository projectRepo;
    private final TopologyRepository topologyRepo;
    private final TagRepository tagRepo;
    private final AuditLogService auditLog;
    private final ObjectMapper objectMapper;

    public record ImportResult(
        boolean dryRun,
        int totalRows,
        int importedCount,
        List<String> errors
    ) {}

    public StandardTagImporter(
        ProjectRepository projectRepo,
        TopologyRepository topologyRepo,
        TagRepository tagRepo,
        AuditLogService auditLog,
        ObjectMapper objectMapper
    ) {
        this.projectRepo = projectRepo;
        this.topologyRepo = topologyRepo;
        this.tagRepo = tagRepo;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
    }

    public void generateTemplate(OutputStream out) {
        List<StandardTagExcelRow> samples = List.of(
            sample("一车间/产线A/主驱动", "电流,关键参数", "ds-modbus-01", "analog-fast",
                "line_a_motor_current", "主电机电流", "Modbus 保持寄存器示例", "HR:0", "FLOAT32", "0.1", "0", "A", "READ", "是", "是"),
            sample("一车间/产线A/主驱动", "状态,联锁", "ds-modbus-01", "status-fast",
                "line_a_motor_run", "主电机运行状态", "Modbus 线圈示例", "COIL:0", "BOOLEAN", "1", "0", "", "READ", "是", "是"),
            sample("一车间/产线A/温控单元", "温度,报警", "ds-s7-01", "analog-slow",
                "line_a_zone1_temp", "温区1温度", "西门子 S7 DB 块示例", "DB1.DBD4", "FLOAT32", "1", "0", "℃", "READ", "是", "是")
        );
        EasyExcel.write(out, StandardTagExcelRow.class).sheet("Tags").doWrite(samples);
    }

    @Transactional
    public ImportResult importExcel(UUID projectId, InputStream in, boolean dryRun) {
        projectRepo.findById(projectId)
            .orElseThrow(() -> new PlatformException("PROJECT_NOT_FOUND", "Project not found: " + projectId));

        List<StandardTagExcelRow> rows = new ArrayList<>();
        EasyExcel.read(in, StandardTagExcelRow.class, new ReadListener<StandardTagExcelRow>() {
            @Override
            public void invoke(StandardTagExcelRow data, AnalysisContext context) {
                rows.add(data);
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {}
        }).sheet().doRead();

        List<String> errors = new ArrayList<>();
        Map<String, UUID> dsByCode = new HashMap<>();
        for (DataSourceDto ds : topologyRepo.findDataSources(projectId)) {
            dsByCode.put(ds.sourceCode(), ds.id());
        }

        Set<String> seenTagCodes = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            int rowNum = i + 2; // 含表头第1行
            StandardTagExcelRow row = rows.get(i);
            validateRow(rowNum, row, dsByCode, seenTagCodes, errors);
        }

        if (!errors.isEmpty() || dryRun) {
            return new ImportResult(dryRun, rows.size(), 0, errors);
        }

        Map<String, UUID> assetCache = new HashMap<>();
        for (AssetNodeDto a : topologyRepo.findAssets(projectId)) {
            assetCache.put(a.assetCode(), a.id());
        }
        Map<String, UUID> groupCache = new HashMap<>();
        for (CollectGroupDto g : topologyRepo.findGroups(projectId)) {
            groupCache.put(g.dataSourceId() + ":" + g.groupCode(), g.id());
        }

        int imported = 0;
        for (StandardTagExcelRow row : rows) {
            UUID assetId = ensureAssetPath(projectId, row.getAssetPath(), assetCache);
            UUID dsId = dsByCode.get(row.getDataSourceCode().trim());
            UUID groupId = ensureGroup(projectId, dsId, row.getGroupCode().trim(), groupCache);

            String semanticJson = toSemanticJson(row.getSemanticTags());
            ValueType valueType = resolveValueType(row.getValueType(), row.getAddress());
            boolean historyEnabled = parseBool(row.getHistoryEnabled(), false);
            boolean enabled = parseBool(row.getEnabled(), true);

            UUID tagId = tagRepo.upsertTag(new TagDefinitionDto(
                null, projectId, assetId,
                row.getTagCode().trim(), row.getTagName().trim(), row.getDescription(),
                "DEVICE", valueType.name(), row.getUnit(),
                semanticJson, "{}", historyEnabled, false, enabled
            ));

            tagRepo.upsertEnabledBinding(new TagBindingDto(
                null, projectId, tagId, dsId, groupId,
                row.getAddress().trim(), "{}",
                isBlank(row.getAccessMode()) ? "READ" : row.getAccessMode().trim().toUpperCase(),
                null,
                parseDecimal(row.getScale(), BigDecimal.ONE),
                parseDecimal(row.getOffset(), BigDecimal.ZERO),
                enabled
            ));
            imported++;
        }

        auditLog.record(projectId, null, "USER", "IMPORT_TAGS", "TAG_BATCH", projectId.toString(),
            "{\"importedCount\":" + imported + "}");
        return new ImportResult(false, rows.size(), imported, List.of());
    }

    private void validateRow(
        int rowNum,
        StandardTagExcelRow row,
        Map<String, UUID> dsByCode,
        Set<String> seenTagCodes,
        List<String> errors
    ) {
        if (isBlank(row.getTagCode())) {
            errors.add("第 " + rowNum + " 行 [Tag编码]: 不能为空");
        } else {
            String code = row.getTagCode().trim();
            if (code.length() > 128) {
                errors.add("第 " + rowNum + " 行 [Tag编码]: 长度不能超过 128");
            } else if (!seenTagCodes.add(code)) {
                errors.add("第 " + rowNum + " 行 [Tag编码]: 表格内重复 " + row.getTagCode());
            }
        }
        if (isBlank(row.getTagName())) {
            errors.add("第 " + rowNum + " 行 [Tag名称]: 不能为空");
        } else if (row.getTagName().trim().length() > 128) {
            errors.add("第 " + rowNum + " 行 [Tag名称]: 长度不能超过 128");
        }
        if (isBlank(row.getDataSourceCode()) || !dsByCode.containsKey(row.getDataSourceCode().trim())) {
            errors.add("第 " + rowNum + " 行 [数据源编码]: 未在项目中找到对应 DataSource (" + row.getDataSourceCode() + ")");
        }
        if (isBlank(row.getGroupCode())) {
            errors.add("第 " + rowNum + " 行 [采集分组]: 不能为空");
        } else if (row.getGroupCode().trim().length() > 64) {
            errors.add("第 " + rowNum + " 行 [采集分组]: 长度不能超过 64");
        }
        if (isBlank(row.getAddress())) {
            errors.add("第 " + rowNum + " 行 [PLC地址]: 不能为空");
        } else if (row.getAddress().trim().length() > 256) {
            errors.add("第 " + rowNum + " 行 [PLC地址]: 长度不能超过 256");
        }
        if (!isBlank(row.getUnit()) && row.getUnit().trim().length() > 32) {
            errors.add("第 " + rowNum + " 行 [单位]: 长度不能超过 32");
        }
        if (!isBlank(row.getValueType())) {
            try {
                ValueType.valueOf(row.getValueType().trim().toUpperCase());
            } catch (Exception e) {
                errors.add("第 " + rowNum + " 行 [数据类型]: 不支持的类型 " + row.getValueType());
            }
        }
        if (!isBlank(row.getAccessMode())) {
            String mode = row.getAccessMode().trim().toUpperCase();
            if (!Set.of("READ", "WRITE", "READ_WRITE").contains(mode)) {
                errors.add("第 " + rowNum + " 行 [读写模式]: 仅支持 READ / WRITE / READ_WRITE");
            }
        }
        if (!isBlank(row.getScale())) {
            try {
                new BigDecimal(row.getScale().trim());
            } catch (NumberFormatException e) {
                errors.add("第 " + rowNum + " 行 [缩放倍率]: 必须为合法数字 " + row.getScale());
            }
        }
        if (!isBlank(row.getOffset())) {
            try {
                new BigDecimal(row.getOffset().trim());
            } catch (NumberFormatException e) {
                errors.add("第 " + rowNum + " 行 [偏移量]: 必须为合法数字 " + row.getOffset());
            }
        }
    }

    private UUID ensureAssetPath(UUID projectId, String assetPath, Map<String, UUID> cache) {
        if (isBlank(assetPath)) {
            return null;
        }
        String[] parts = assetPath.trim().split("/");
        UUID parentId = null;
        StringBuilder pathCode = new StringBuilder();
        for (String rawPart : parts) {
            String name = rawPart.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!pathCode.isEmpty()) {
                pathCode.append("/");
            }
            pathCode.append(name);
            String code = pathCode.toString();
            UUID existing = cache.get(code);
            if (existing != null) {
                parentId = existing;
            } else {
                UUID created = topologyRepo.insertAsset(
                    new AssetNodeDto(null, projectId, parentId, code, name, "NODE", 0, "{}")
                );
                cache.put(code, created);
                parentId = created;
            }
        }
        return parentId;
    }

    private UUID ensureGroup(UUID projectId, UUID dsId, String groupCode, Map<String, UUID> cache) {
        String key = dsId + ":" + groupCode;
        UUID existing = cache.get(key);
        if (existing != null) {
            return existing;
        }
        UUID created = topologyRepo.insertGroup(
            new CollectGroupDto(null, projectId, dsId, groupCode, groupCode, 1000, 3000, 500, true)
        );
        cache.put(key, created);
        return created;
    }

    private String toSemanticJson(String semanticTags) {
        if (isBlank(semanticTags)) {
            return "[]";
        }
        List<String> list = Arrays.stream(semanticTags.split("[,，]"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static ValueType resolveValueType(String explicit, String address) {
        if (!isBlank(explicit)) {
            return ValueType.valueOf(explicit.trim().toUpperCase());
        }
        String addr = address.trim().toUpperCase();
        if (addr.startsWith("COIL:") || addr.startsWith("DI:") || addr.startsWith("%MX") || addr.startsWith("%IX") || addr.startsWith("%QX") || addr.contains(".DBX")) {
            return ValueType.BOOLEAN;
        }
        return ValueType.INT16;
    }

    private static BigDecimal parseDecimal(String raw, BigDecimal fallback) {
        if (isBlank(raw)) {
            return fallback;
        }
        return new BigDecimal(raw.trim());
    }

    private static boolean parseBool(String raw, boolean fallback) {
        if (isBlank(raw)) {
            return fallback;
        }
        String v = raw.trim().toLowerCase();
        return v.equals("true") || v.equals("1") || v.equals("是") || v.equals("yes");
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static StandardTagExcelRow sample(
        String assetPath, String semanticTags, String dsCode, String groupCode,
        String tagCode, String tagName, String desc, String address,
        String valueType, String scale, String offset, String unit,
        String accessMode, String history, String enabled
    ) {
        StandardTagExcelRow r = new StandardTagExcelRow();
        r.setAssetPath(assetPath);
        r.setSemanticTags(semanticTags);
        r.setDataSourceCode(dsCode);
        r.setGroupCode(groupCode);
        r.setTagCode(tagCode);
        r.setTagName(tagName);
        r.setDescription(desc);
        r.setAddress(address);
        r.setValueType(valueType);
        r.setScale(scale);
        r.setOffset(offset);
        r.setUnit(unit);
        r.setAccessMode(accessMode);
        r.setHistoryEnabled(history);
        r.setEnabled(enabled);
        return r;
    }
}
