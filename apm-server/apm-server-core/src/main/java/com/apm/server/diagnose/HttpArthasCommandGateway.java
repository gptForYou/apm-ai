package com.apm.server.diagnose;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 基于 Arthas Http API 的命令网关实现。
 * <p>
 * 请求：POST {baseUrl}/api，body = {"action":"exec","command":"...","execTimeout":"..."}
 * 响应：结构化 JSON，参考 https://arthas.aliyun.com/doc/http-api.html
 */
@Component
public class HttpArthasCommandGateway implements ArthasCommandGateway {

    private static final Logger logger = LoggerFactory.getLogger(HttpArthasCommandGateway.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ArthasDiagnoseProperties properties;

    public HttpArthasCommandGateway(ArthasDiagnoseProperties properties) {
        this.properties = properties;
    }

    @Override
    public ArthasExecResult exec(String command, long timeoutMs) throws Exception {
        return exec(command, timeoutMs, properties.getBaseUrl());
    }

    public ArthasExecResult exec(String command, long timeoutMs, String baseUrl) throws Exception {
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            throw new IllegalStateException("apm.diagnose.base-url 未配置");
        }

        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("action", "exec");
        payload.put("command", command);
        payload.put("execTimeout", String.valueOf(timeoutMs));

        String body = objectMapper.writeValueAsString(payload);
        String url = baseUrl.trim().replaceAll("/+$", "") + "/api";

        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setConnectTimeout(Math.min((int) timeoutMs, 5000));
            conn.setReadTimeout((int) timeoutMs + 5000);
            conn.setDoOutput(true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String respText = readAll(is);

            ArthasExecResult result = parse(command, respText);
            if (code >= 400) {
                logger.warn("[Diagnose] Arthas http {} for cmd={}: {}", code, command, respText);
                result.setState("FAILED");
            }
            return result;
        } finally {
            conn.disconnect();
        }
    }

    @SuppressWarnings("unchecked")
    private ArthasExecResult parse(String command, String json) {
        ArthasExecResult result = new ArthasExecResult();
        result.setRawJson(json);
        try {
            JsonNode root = objectMapper.readTree(json);
            result.setState(root.path("state").asText(""));
            JsonNode body = root.path("body");
            result.setJobStatus(body.path("jobStatus").asText(""));
            result.setTimeExpired(body.path("timeExpired").asBoolean(false));

            List<Map<String, Object>> results = new ArrayList<>();
            for (JsonNode r : body.path("results")) {
                results.add(objectMapper.convertValue(r, Map.class));
            }
            result.setResults(results);

            for (Map<String, Object> r : results) {
                Object sc = r.get("statusCode");
                if (sc instanceof Number) {
                    result.setStatusCode(((Number) sc).intValue());
                    break;
                }
            }
        } catch (Exception e) {
            logger.warn("[Diagnose] 解析 Arthas 响应失败 cmd={}: {}", command, e.getMessage());
            result.setState("FAILED");
            result.setStatusCode(-1);
        }
        return result;
    }

    private String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
