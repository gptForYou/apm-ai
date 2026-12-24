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
    /** 分析引擎：legacy（默认）/ agentscope；非法值由共享模块按 legacy 处理。 */
    private String engine = "legacy";
    private Llm llm = new Llm();
    private Cache cache = new Cache();
    private Analysis analysis = new Analysis();
    private Autonomy autonomy = new Autonomy();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getEngine() { return engine; }
    public void setEngine(String engine) { this.engine = engine; }
    public Autonomy getAutonomy() { return autonomy; }
    public void setAutonomy(Autonomy autonomy) { this.autonomy = autonomy; }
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
        /** Nucleus sampling: 0~1, 默认 1.0；仅非默认值时发送 */
        private double topP = 1.0;
        /** Top-K 采样：0 表示不发送（并非所有厂商支持） */
        private int topK = 0;
        /** 频率惩罚：-2~2，0 表示不发送 */
        private double frequencyPenalty = 0.0;
        /** 存在惩罚：-2~2，0 表示不发送 */
        private double presencePenalty = 0.0;
        /** 停止词，多个用换行或逗号分隔 */
        private String stop = "";
        /** 随机种子，null 表示不发送 */
        private Integer seed;
        /** 自定义请求参数 JSON（对象），合并到请求体，不覆盖核心字段 */
        private String extraBody = "";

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
        public double getTopP() { return topP; }
        public void setTopP(double topP) { this.topP = topP; }
        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }
        public double getFrequencyPenalty() { return frequencyPenalty; }
        public void setFrequencyPenalty(double frequencyPenalty) { this.frequencyPenalty = frequencyPenalty; }
        public double getPresencePenalty() { return presencePenalty; }
        public void setPresencePenalty(double presencePenalty) { this.presencePenalty = presencePenalty; }
        public String getStop() { return stop; }
        public void setStop(String stop) { this.stop = stop; }
        public Integer getSeed() { return seed; }
        public void setSeed(Integer seed) { this.seed = seed; }
        public String getExtraBody() { return extraBody; }
        public void setExtraBody(String extraBody) { this.extraBody = extraBody; }
    }

    public static class Autonomy {
        /** 自动化阶段：off/readonly/confirm-fix/auto-fix/autonomous；仅 autonomous 允许沙箱。 */
        private String stage = "readonly";

        public String getStage() { return stage; }
        public void setStage(String stage) { this.stage = stage; }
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
