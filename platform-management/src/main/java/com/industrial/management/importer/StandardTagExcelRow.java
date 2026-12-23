package com.industrial.management.importer;

import com.alibaba.excel.annotation.ExcelProperty;

/**
 * 标准扁平化 Tag/Binding 导入导出 Excel 行模型（行业无关）。
 */
public class StandardTagExcelRow {
    @ExcelProperty("资产路径")
    private String assetPath;

    @ExcelProperty("语义标签")
    private String semanticTags;

    @ExcelProperty("数据源编码")
    private String dataSourceCode;

    @ExcelProperty("采集分组")
    private String groupCode;

    @ExcelProperty("Tag编码")
    private String tagCode;

    @ExcelProperty("Tag名称")
    private String tagName;

    @ExcelProperty("描述")
    private String description;

    @ExcelProperty("PLC地址")
    private String address;

    @ExcelProperty("数据类型")
    private String valueType;

    @ExcelProperty("缩放")
    private String scale;

    @ExcelProperty("偏移")
    private String offset;

    @ExcelProperty("单位")
    private String unit;

    @ExcelProperty("读写模式")
    private String accessMode;

    @ExcelProperty("记录历史")
    private String historyEnabled;

    @ExcelProperty("启用")
    private String enabled;

    public String getAssetPath() { return assetPath; }
    public void setAssetPath(String assetPath) { this.assetPath = assetPath; }
    public String getSemanticTags() { return semanticTags; }
    public void setSemanticTags(String semanticTags) { this.semanticTags = semanticTags; }
    public String getDataSourceCode() { return dataSourceCode; }
    public void setDataSourceCode(String dataSourceCode) { this.dataSourceCode = dataSourceCode; }
    public String getGroupCode() { return groupCode; }
    public void setGroupCode(String groupCode) { this.groupCode = groupCode; }
    public String getTagCode() { return tagCode; }
    public void setTagCode(String tagCode) { this.tagCode = tagCode; }
    public String getTagName() { return tagName; }
    public void setTagName(String tagName) { this.tagName = tagName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getValueType() { return valueType; }
    public void setValueType(String valueType) { this.valueType = valueType; }
    public String getScale() { return scale; }
    public void setScale(String scale) { this.scale = scale; }
    public String getOffset() { return offset; }
    public void setOffset(String offset) { this.offset = offset; }
    public String getUnit() { return unit; }
    public void setUnit(String unit) { this.unit = unit; }
    public String getAccessMode() { return accessMode; }
    public void setAccessMode(String accessMode) { this.accessMode = accessMode; }
    public String getHistoryEnabled() { return historyEnabled; }
    public void setHistoryEnabled(String historyEnabled) { this.historyEnabled = historyEnabled; }
    public String getEnabled() { return enabled; }
    public void setEnabled(String enabled) { this.enabled = enabled; }
}
