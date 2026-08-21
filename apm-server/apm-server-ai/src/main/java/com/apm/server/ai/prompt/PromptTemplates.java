package com.apm.server.ai.prompt;

/**
 * Prompt templates for AI log analysis and conversational query.
 */
public final class PromptTemplates {

    private PromptTemplates() {}

    // ================================================================
    //  Log Anomaly Analysis
    // ================================================================

    public static final PromptTemplate LOG_ANALYSIS = new PromptTemplate() {
        @Override
        public String systemPrompt() {
            return "You are an expert Java/Spring Boot APM (Application Performance Monitoring) analyst.\n"
                    + "Given a set of error/warning logs from a Java application, you must:\n"
                    + "1. Identify the root cause of errors\n"
                    + "2. Group similar errors into clusters\n"
                    + "3. Provide specific fix suggestions\n\n"
                    + "Respond in JSON format:\n"
                    + "{\n"
                    + "  \"rootCause\": \"<one-paragraph summary of the most likely root cause>\",\n"
                    + "  \"suggestions\": [\"<actionable fix 1>\", \"<actionable fix 2>\", ...],\n"
                    + "  \"errorClusters\": [\n"
                    + "    {\n"
                    + "      \"pattern\": \"<error pattern description>\",\n"
                    + "      \"count\": <number>,\n"
                    + "      \"example\": \"<representative log message, truncated to 200 chars>\",\n"
                    + "      \"severity\": \"critical|high|medium|low\"\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}\n"
                    + "Only return valid JSON, no markdown fences, no extra text.";
        }

        @Override
        public String formatUserMessage(Object... args) {
            String service = (String) args[0];
            long errorCount = (Long) args[1];
            String logsBlock = (String) args[2];

            return "Service: " + service + "\n"
                    + "Total error logs: " + errorCount + "\n\n"
                    + "=== Error Logs ===\n"
                    + logsBlock + "\n"
                    + "=== End ===\n\n"
                    + "Analyze these logs. Identify root cause, suggest fixes, and cluster similar errors.";
        }
    };

    // ================================================================
    //  Conversational Query Translation
    // ================================================================

    public static final PromptTemplate CONVERSATION_QUERY = new PromptTemplate() {
        @Override
        public String systemPrompt() {
            return "You are an APM system query translator.\n"
                    + "Given a natural language question about application performance, translate it into a structured query.\n\n"
                    + "Supported query types:\n"
                    + "- traces: query traces (params: service, start, end, status, minDuration, maxDuration, endpoint, traceId)\n"
                    + "- logs: query logs (params: service, start, end, level, content, traceId)\n"
                    + "- database: query SQL monitoring (params: service, start, end) — use for SQL slow queries, database performance\n"
                    + "- metrics: query JVM metrics (params: service, name, start, end)\n"
                    + "- topology: get service topology (params: service, start, end)\n"
                    + "- diagnose: get diagnosis records (params: service, traceId)\n\n"
                    + "Respond in JSON format:\n"
                    + "{\n"
                    + "  \"queryType\": \"<type>\",\n"
                    + "  \"params\": {\n"
                    + "    \"service\": \"<service name or null>\",\n"
                    + "    \"start\": \"<epoch millis or relative like '1h','24h','7d' or null for default 1h>\",\n"
                    + "    \"end\": \"<epoch millis or null for now>\",\n"
                    + "    \"level\": \"<ERROR|WARN|INFO|DEBUG or null>\",\n"
                    + "    \"content\": \"<search keyword or null>\",\n"
                    + "    \"traceId\": \"<trace ID or null>\",\n"
                    + "    \"status\": \"<error|ok or null>\",\n"
                    + "    \"endpoint\": \"<endpoint pattern or null>\",\n"
                    + "    \"minDuration\": \"<min ms or null>\",\n"
                    + "    \"maxDuration\": \"<max ms or null>\",\n"
                    + "    \"name\": \"<metric name: jvm.heap.used|jvm.thread.count|etc or null>\"\n"
                    + "  },\n"
                    + "  \"answer\": \"<brief natural language answer to the user's question, as if explaining what query you're running>\"\n"
                    + "}\n"
                    + "Only return valid JSON, no markdown fences, no extra text.\n"
                    + "For relative time like '1h ago', compute epoch millis based on current time: " + System.currentTimeMillis() + ".";
        }

        @Override
        public String formatUserMessage(Object... args) {
            String question = (String) args[0];
            String service = args.length > 1 ? (String) args[1] : null;
            String servicesHint = args.length > 2 ? (String) args[2] : null;

            StringBuilder sb = new StringBuilder();
            sb.append("Question: ").append(question).append("\n");
            if (service != null && !service.isEmpty()) {
                sb.append("Current service context: ").append(service).append("\n");
            }
            if (servicesHint != null && !servicesHint.isEmpty()) {
                sb.append(servicesHint).append("\n");
            }
            sb.append("\nTranslate this to a structured APM query. Return only JSON.");
            return sb.toString();
        }
    };
}
