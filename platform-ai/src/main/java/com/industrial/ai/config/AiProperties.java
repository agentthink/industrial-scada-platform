package com.industrial.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 助手配置属性，支持任意 OpenAI 兼容协议端点（本地 Ollama 或云端 API）。
 */
@ConfigurationProperties(prefix = "platform.ai")
public class AiProperties {
    private boolean enabled = false;
    private String baseUrl = "http://localhost:11434/v1";
    private String apiKey = "";
    private String model = "qwen2.5:7b";
    private int timeoutSeconds = 60;
    private int maxToolRounds = 5;
    private double temperature = 0.1;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public int getMaxToolRounds() {
        return maxToolRounds;
    }

    public void setMaxToolRounds(int maxToolRounds) {
        this.maxToolRounds = maxToolRounds;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }
}
