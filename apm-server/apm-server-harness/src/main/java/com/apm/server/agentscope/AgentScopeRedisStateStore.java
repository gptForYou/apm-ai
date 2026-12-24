package com.apm.server.agentscope;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import io.agentscope.core.util.JsonUtils;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 基于服务端共享 Redis 的 AgentStateStore。
 *
 * <p>复用 Spring Boot 的 {@link StringRedisTemplate}（`spring.data.redis.*`），不引入
 * agentscope-extensions-redis 的 Jedis/Redisson/Lettuce 三套客户端。所有 key 使用
 * `apm:agentscope:` 前缀，并按 `(userId, sessionId)` 隔离。</p>
 *
 * <p>状态值使用 AgentScope 的 JSON codec 序列化为字符串；列表状态使用 Jackson 反序列化
 * 为具体元素类型。该实现不声明版本化能力，沿用 AgentStateStore 的 last-writer-wins 语义。</p>
 */
public class AgentScopeRedisStateStore implements AgentStateStore {

    private static final String PREFIX = "apm:agentscope:";
    private static final String ANON_USER = "__anon__";
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final StringRedisTemplate redis;

    public AgentScopeRedisStateStore(StringRedisTemplate redis) {
        this.redis = Objects.requireNonNull(redis, "redis template must not be null");
    }

    @Override
    public void save(String userId, String sessionId, String key, State value) {
        redis.opsForValue().set(stateKey(userId, sessionId, key),
                JsonUtils.getJsonCodec().toJson(value));
        redis.opsForSet().add(keysKey(userId, sessionId), key);
        redis.opsForSet().add(sessionsKey(userId), requireSession(sessionId));
    }

    @Override
    public void save(String userId, String sessionId, String key, List<? extends State> values) {
        try {
            redis.opsForValue().set(stateKey(userId, sessionId, key),
                    MAPPER.writeValueAsString(values == null ? List.of() : values));
            redis.opsForSet().add(keysKey(userId, sessionId), key);
            redis.opsForSet().add(sessionsKey(userId), requireSession(sessionId));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize AgentScope state list", e);
        }
    }

    @Override
    public <T extends State> Optional<T> get(
            String userId, String sessionId, String key, Class<T> type) {
        String json = redis.opsForValue().get(stateKey(userId, sessionId, key));
        if (json == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(JsonUtils.getJsonCodec().fromJson(json, type));
    }

    @Override
    public <T extends State> List<T> getList(
            String userId, String sessionId, String key, Class<T> itemType) {
        String json = redis.opsForValue().get(stateKey(userId, sessionId, key));
        if (json == null) {
            return List.of();
        }
        try {
            return MAPPER.readValue(json,
                    MAPPER.getTypeFactory().constructCollectionType(ArrayList.class, itemType));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize AgentScope state list", e);
        }
    }

    @Override
    public boolean exists(String userId, String sessionId) {
        return Boolean.TRUE.equals(redis.hasKey(keysKey(userId, sessionId)));
    }

    @Override
    public void delete(String userId, String sessionId) {
        Set<String> keys = redis.opsForSet().members(keysKey(userId, sessionId));
        if (keys != null && !keys.isEmpty()) {
            List<String> stateKeys = new ArrayList<>();
            for (String key : keys) {
                stateKeys.add(stateKey(userId, sessionId, key));
            }
            redis.delete(stateKeys);
        }
        redis.delete(keysKey(userId, sessionId));
        redis.opsForSet().remove(sessionsKey(userId), requireSession(sessionId));
    }

    @Override
    public void delete(String userId, String sessionId, String key) {
        redis.delete(stateKey(userId, sessionId, key));
        redis.opsForSet().remove(keysKey(userId, sessionId), key);
    }

    @Override
    public Set<String> listSessionIds(String userId) {
        Set<String> sessions = redis.opsForSet().members(sessionsKey(userId));
        return sessions == null ? Set.of() : new LinkedHashSet<>(sessions);
    }

    @Override
    public void close() {
        // 复用服务端共享连接，不关闭 StringRedisTemplate。
    }

    private static String stateKey(String userId, String sessionId, String key) {
        return PREFIX + "state:" + safe(userId) + ":" + safe(sessionId) + ":" + safe(key);
    }

    private static String keysKey(String userId, String sessionId) {
        return PREFIX + "keys:" + safe(userId) + ":" + safe(sessionId);
    }

    private static String sessionsKey(String userId) {
        return PREFIX + "sessions:" + safe(userId);
    }

    private static String safe(String value) {
        if (value == null || value.isBlank()) {
            return ANON_USER;
        }
        if (value.matches("^[a-zA-Z0-9_.-]+$")) {
            return value;
        }
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String requireSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        return sessionId;
    }
}
