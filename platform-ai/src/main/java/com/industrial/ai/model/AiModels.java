package com.industrial.ai.model;

import java.util.List;
import java.util.UUID;

/**
 * AI 问数助手 API 请求、响应及前端趋势绘图数据结构。
 */
public final class AiModels {
    private AiModels() {}

    public record ChatMessageItem(
        String role,
        String content
    ) {}

    public record ChatRequest(
        UUID projectId,
        String question,
        List<ChatMessageItem> history
    ) {}

    public record AiStatusResponse(
        boolean enabled,
        boolean configured,
        String mode,
        String engine,
        String baseUrl,
        String model
    ) {}

    public record ToolTraceDto(
        String name,
        String arguments,
        String summary
    ) {}

    public record ReferencedTagDto(
        String tagId,
        String tagCode,
        String tagName,
        String assetPath,
        String unit,
        Object value,
        String quality,
        String timestamp
    ) {}

    public record ChartPointDto(
        String ts,
        Double value
    ) {}

    public record ChartSeriesDto(
        String tagId,
        String tagCode,
        String tagName,
        String unit,
        List<ChartPointDto> points
    ) {}

    public record ChatResponse(
        String reply,
        String mode,
        String model,
        long latencyMs,
        List<ToolTraceDto> toolCalls,
        List<ReferencedTagDto> referencedTags,
        List<ChartSeriesDto> chartSeries
    ) {}
}
