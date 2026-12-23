package com.industrial.web.controller;

import com.industrial.ai.model.AiModels.AiStatusResponse;
import com.industrial.ai.model.AiModels.ChatRequest;
import com.industrial.ai.model.AiModels.ChatResponse;
import com.industrial.ai.service.AiAssistantService;
import org.springframework.web.bind.annotation.*;

/**
 * AI 自然语言问数与趋势分析助手 REST 接口。
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AiAssistantController {
    private final AiAssistantService aiAssistantService;

    public AiAssistantController(AiAssistantService aiAssistantService) {
        this.aiAssistantService = aiAssistantService;
    }

    @GetMapping("/status")
    public AiStatusResponse status() {
        return aiAssistantService.status();
    }

    @PostMapping("/chat")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        return aiAssistantService.chat(request);
    }
}
