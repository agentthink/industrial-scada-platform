package com.industrial.web.controller;

import com.industrial.application.ViewConfigService;
import com.industrial.application.ViewConfigService.ViewSummary;
import com.industrial.common.exception.PlatformException;
import com.industrial.pipeline.TagDataPipeline;
import com.industrial.pipeline.TagDataPipeline.ConsumerMetrics;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 组态运行态视图与平台运行诊断接口。
 */
@RestController
@RequestMapping("/api/v1")
public class RuntimeController {
    private static final int MAX_VIEW_JSON_BYTES = 1_048_576;
    private final ViewConfigService viewConfigService;
    private final TagDataPipeline pipeline;

    public RuntimeController(ViewConfigService viewConfigService, TagDataPipeline pipeline) {
        this.viewConfigService = viewConfigService;
        this.pipeline = pipeline;
    }

    @GetMapping("/views")
    public List<ViewSummary> listViews(@RequestParam UUID projectId) {
        return viewConfigService.listViews(projectId);
    }

    @PostMapping("/views")
    public Map<String, UUID> saveView(@RequestBody String configJson) {
        validatePayload(configJson);
        return Map.of("id", viewConfigService.saveOrUpdate(configJson, null));
    }

    @PostMapping("/views/validate")
    public Map<String, Object> validateView(@RequestBody String configJson) {
        validatePayload(configJson);
        List<String> errors = viewConfigService.validate(configJson);
        return Map.of("valid", errors.isEmpty(), "errors", errors);
    }

    private static void validatePayload(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            throw new PlatformException("VIEW_EMPTY_CONFIG", "View configuration JSON must not be blank");
        }
        if (configJson.length() > MAX_VIEW_JSON_BYTES) {
            throw new PlatformException("VIEW_CONFIG_TOO_LARGE", "View configuration exceeds 1 MB limit");
        }
    }

    @GetMapping("/diagnostics/pipeline")
    public Map<String, ConsumerMetrics> pipelineMetrics() {
        return pipeline.metrics();
    }
}
