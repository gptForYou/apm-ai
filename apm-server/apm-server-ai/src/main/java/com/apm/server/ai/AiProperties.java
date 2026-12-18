package com.apm.server.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI 模块配置
 * apm.ai.enabled / apm.ai.llm.* / apm.ai.cache.*
 */
@Component
@ConfigurationProperties(prefix = "apm.ai")
@ConditionalOnProperty(prefix = "apm.ai", name = "enabled", havingValue = "true")
public class AiProperties {

    private boolean enabled = false;
    private Llm llm = new Llm();
    private Cache cache = new Cache();
    private Analysis analysis = new Analysis();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Llm getLlm() { return llm; }
    public void setLlm(Llm llm) { this.llm = llm; }
    public Cache getCache() { return cache; }
    public void setCache(Cache cache) { this.cache = cache; }
    public Analysis getAnalysis() { return analysis; }
    public void setAnalysis(Analysis analysis) { this.analysis = analysis; }

    public static class Llm {
        /** OpenAI-compatible API endpoint, e.g. https://api.openai.com/v1/chat/completions */
        private String endpoint = "https://api.openai.com/v1/chat/completions";
        private String apiKey = "";
        private String model = "gpt-4o-mini";
        private int timeoutMs = 60000;
        private int maxTokens = 2048;
        private double temperature = 0.3;

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
        public int getMaxTokens() { return maxTokens; }
        public void setMaxTokens(int maxTokens) { this.maxTokens = maxTokens; }
        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }
    }

    public static class Cache {
        private boolean enabled = true;
        private int maxEntries = 200;
        private long ttlMinutes = 30;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public int getMaxEntries() { return maxEntries; }
        public void setMaxEntries(int maxEntries) { this.maxEntries = maxEntries; }
        public long getTtlMinutes() { return ttlMinutes; }
        public void setTtlMinutes(long ttlMinutes) { this.ttlMinutes = ttlMinutes; }
    }

    public static class Analysis {
        /** Maximum error logs sent to LLM per analysis request */
        private int maxLogsPerRequest = 50;
        /** Time window (ms) for automatic analysis */
        private long windowMs = 3600000;
        /** Minimum error count to trigger analysis */
        private int minErrorCount = 3;
        /** Bounded read-only analysis agent settings */
        private Agent agent = new Agent();

        public int getMaxLogsPerRequest() { return maxLogsPerRequest; }
        public void setMaxLogsPerRequest(int maxLogsPerRequest) { this.maxLogsPerRequest = maxLogsPerRequest; }
        public long getWindowMs() { return windowMs; }
        public void setWindowMs(long windowMs) { this.windowMs = windowMs; }
        public int getMinErrorCount() { return minErrorCount; }
        public void setMinErrorCount(int minErrorCount) { this.minErrorCount = minErrorCount; }
        public Agent getAgent() { return agent; }
        public void setAgent(Agent agent) { this.agent = agent; }
    }

    public static class Agent {
        /** Enable bounded multi-step read-only analysis agent */
        private boolean enabled = true;
        /** Maximum tool-capable investigation rounds before final synthesis */
        private int maxSteps = 4;
        /** Maximum tool calls executed per round */
        private int maxToolCallsPerStep = 3;
        /** Max characters of each tool observation returned to the LLM */
        private int maxToolResultChars = 4000;
        /** Max wall-clock duration for the whole agent investigation (ms) */
        private long maxDurationMs = 120000;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public int getMaxSteps() { return maxSteps; }
        public void setMaxSteps(int maxSteps) { this.maxSteps = maxSteps; }
        public int getMaxToolCallsPerStep() { return maxToolCallsPerStep; }
        public void setMaxToolCallsPerStep(int maxToolCallsPerStep) { this.maxToolCallsPerStep = maxToolCallsPerStep; }
        public int getMaxToolResultChars() { return maxToolResultChars; }
        public void setMaxToolResultChars(int maxToolResultChars) { this.maxToolResultChars = maxToolResultChars; }
        public long getMaxDurationMs() { return maxDurationMs; }
        public void setMaxDurationMs(long maxDurationMs) { this.maxDurationMs = maxDurationMs; }
    }
}
