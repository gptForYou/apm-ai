package com.apm.server.agentscope;

/**
 * 中性的模型参数对象，由调用方（apm-server-ai / apm-server-fix）从各自配置类映射。
 *
 * <p>共享模块不依赖调用方配置类，避免 core/ai/fix 与 harness 之间形成循环依赖。</p>
 */
public class AgentScopeModelOptions {

    private String endpoint = "";
    private String apiKey = "";
    private String model = "";
    private int timeoutMs = 60000;
    private int maxTokens = 2048;
    private double temperature = 0.3;
    private double topP = 1.0;
    private int topK = 0;
    private double frequencyPenalty = 0.0;
    private double presencePenalty = 0.0;
    private String stop = "";
    private Integer seed;
    private String extraBody = "";

    public String getEndpoint() {
        return endpoint;
    }

    public AgentScopeModelOptions endpoint(String endpoint) {
        this.endpoint = endpoint;
        return this;
    }

    public String getApiKey() {
        return apiKey;
    }

    public AgentScopeModelOptions apiKey(String apiKey) {
        this.apiKey = apiKey;
        return this;
    }

    public String getModel() {
        return model;
    }

    public AgentScopeModelOptions model(String model) {
        this.model = model;
        return this;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public AgentScopeModelOptions timeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
        return this;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public AgentScopeModelOptions maxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
        return this;
    }

    public double getTemperature() {
        return temperature;
    }

    public AgentScopeModelOptions temperature(double temperature) {
        this.temperature = temperature;
        return this;
    }

    public double getTopP() {
        return topP;
    }

    public AgentScopeModelOptions topP(double topP) {
        this.topP = topP;
        return this;
    }

    public int getTopK() {
        return topK;
    }

    public AgentScopeModelOptions topK(int topK) {
        this.topK = topK;
        return this;
    }

    public double getFrequencyPenalty() {
        return frequencyPenalty;
    }

    public AgentScopeModelOptions frequencyPenalty(double frequencyPenalty) {
        this.frequencyPenalty = frequencyPenalty;
        return this;
    }

    public double getPresencePenalty() {
        return presencePenalty;
    }

    public AgentScopeModelOptions presencePenalty(double presencePenalty) {
        this.presencePenalty = presencePenalty;
        return this;
    }

    public String getStop() {
        return stop;
    }

    public AgentScopeModelOptions stop(String stop) {
        this.stop = stop;
        return this;
    }

    public Integer getSeed() {
        return seed;
    }

    public AgentScopeModelOptions seed(Integer seed) {
        this.seed = seed;
        return this;
    }

    public String getExtraBody() {
        return extraBody;
    }

    public AgentScopeModelOptions extraBody(String extraBody) {
        this.extraBody = extraBody;
        return this;
    }
}
