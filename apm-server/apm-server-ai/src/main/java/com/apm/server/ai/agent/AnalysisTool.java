package com.apm.server.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A read-only tool that can be invoked by the bounded analysis agent.
 * Implementations must never mutate storage or execute external commands.
 */
public interface AnalysisTool {

    String name();

    /** Human/LLM readable description including accepted JSON arguments. */
    String description();

    ToolResult execute(JsonNode arguments);

    /**
     * Result of a tool invocation, formatted for both UI summary and LLM observation.
     */
    class ToolResult {
        private final boolean success;
        private final String summary;
        private final String data;

        public ToolResult(boolean success, String summary, String data) {
            this.success = success;
            this.summary = summary;
            this.data = data == null ? "" : data;
        }

        public static ToolResult success(String summary, String data) {
            return new ToolResult(true, summary, data);
        }

        public static ToolResult failure(String message) {
            return new ToolResult(false, message, "");
        }

        public boolean isSuccess() { return success; }
        public String getSummary() { return summary; }
        public String getData() { return data; }
    }
}
