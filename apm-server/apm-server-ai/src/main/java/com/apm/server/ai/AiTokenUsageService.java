package com.apm.server.ai;

import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.ai.dto.TokenUsageRecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory token usage statistics for AI analysis, conversation query and fix requests.
 *
 * <p>Records per-request token usage and cache status, and keeps aggregate totals.
 * The newest records are retained up to {@link #MAX_RECORDS}.</p>
 */
public class AiTokenUsageService {

    private static final int MAX_RECORDS = 500;

    private final AiResultCache cache;
    private final Deque<TokenUsageRecord> records = new ArrayDeque<>();
    private final AtomicLong idGen = new AtomicLong();

    private final AtomicLong totalRequests = new AtomicLong();
    private final AtomicLong analysisRequests = new AtomicLong();
    private final AtomicLong queryRequests = new AtomicLong();
    private final AtomicLong fixRequests = new AtomicLong();
    private final AtomicLong llmCalls = new AtomicLong();
    private final AtomicLong promptTokens = new AtomicLong();
    private final AtomicLong completionTokens = new AtomicLong();
    private final AtomicLong totalTokens = new AtomicLong();
    private final AtomicLong cachedTokens = new AtomicLong();
    private final AtomicLong cacheHitRequests = new AtomicLong();

    public AiTokenUsageService(AiResultCache cache) {
        this.cache = cache;
    }

    /**
     * Record one AI request.
     *
     * @param type      analysis | query | fix
     * @param model     LLM model used (may be null for cache hit when unknown)
     * @param usage     token usage consumed by this request (zero for cache hit)
     * @param cacheHit  whether the response came from local result cache
     * @param durationMs request wall-clock duration
     * @param target    service name / question / trace id
     */
    public TokenUsageRecord record(String type, String model, TokenUsage usage,
                                   boolean cacheHit, long durationMs, String target) {
        TokenUsage effective = usage == null ? TokenUsage.zero() : usage;
        TokenUsageRecord record = new TokenUsageRecord();
        record.setId(idGen.incrementAndGet());
        record.setType(type);
        record.setTimestamp(System.currentTimeMillis());
        record.setModel(model);
        record.setTarget(truncate(target, 200));
        record.setPromptTokens(effective.getPromptTokens());
        record.setCompletionTokens(effective.getCompletionTokens());
        record.setTotalTokens(effective.getTotalTokens());
        record.setCachedTokens(effective.getCachedTokens());
        record.setLlmCalls(cacheHit ? 0 : effective.getCalls());
        record.setCacheHit(cacheHit);
        record.setDurationMs(Math.max(0, durationMs));

        synchronized (records) {
            records.addFirst(record);
            while (records.size() > MAX_RECORDS) {
                records.removeLast();
            }
        }

        totalRequests.incrementAndGet();
        if ("analysis".equals(type)) {
            analysisRequests.incrementAndGet();
        } else if ("query".equals(type)) {
            queryRequests.incrementAndGet();
        } else if ("fix".equals(type)) {
            fixRequests.incrementAndGet();
        }
        if (cacheHit) {
            cacheHitRequests.incrementAndGet();
        }
        llmCalls.addAndGet(record.getLlmCalls());
        promptTokens.addAndGet(record.getPromptTokens());
        completionTokens.addAndGet(record.getCompletionTokens());
        totalTokens.addAndGet(record.getTotalTokens());
        cachedTokens.addAndGet(record.getCachedTokens());
        return record;
    }

    /**
     * Aggregate statistics + recent records (newest first).
     */
    public Map<String, Object> stats(int limit) {
        int safeLimit = Math.max(1, Math.min(MAX_RECORDS, limit));
        List<TokenUsageRecord> snapshot;
        synchronized (records) {
            snapshot = new ArrayList<>(Math.min(safeLimit, records.size()));
            int i = 0;
            for (TokenUsageRecord record : records) {
                if (i++ >= safeLimit) {
                    break;
                }
                snapshot.add(record);
            }
        }

        long totalReq = totalRequests.get();
        long hits = cacheHitRequests.get();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalRequests", totalReq);
        summary.put("analysisRequests", analysisRequests.get());
        summary.put("queryRequests", queryRequests.get());
        summary.put("fixRequests", fixRequests.get());
        summary.put("llmCalls", llmCalls.get());
        summary.put("promptTokens", promptTokens.get());
        summary.put("completionTokens", completionTokens.get());
        summary.put("totalTokens", totalTokens.get());
        summary.put("cachedTokens", cachedTokens.get());
        summary.put("cacheHitRequests", hits);
        summary.put("cacheHitRate", totalReq > 0 ? Math.round(hits * 10000.0 / totalReq) / 10000.0 : 0.0);
        summary.put("resultCache", cache != null ? cache.stats() : new LinkedHashMap<String, Object>());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("records", snapshot);
        return result;
    }

    public int cacheEntries() {
        return cache != null ? cache.size() : 0;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
