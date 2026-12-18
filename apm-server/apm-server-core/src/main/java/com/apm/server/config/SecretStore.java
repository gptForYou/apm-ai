package com.apm.server.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地加密密钥存储 —— 保存通过系统设置界面配置的 LLM API Key / Git Token。
 * <p>
 * 密钥值使用 AES-256-GCM 加密后写入 {@code system-config.secrets.json}，
 * 加密密钥保存在同目录的 {@code system-config.secrets.key}，两个文件均不纳入版本控制；
 * {@code system-config.json} 中始终只保留空字符串。
 * <p>
 * 环境变量（DASHSCOPE_API_KEY / APM_FIX_GIT_TOKEN）优先级高于此处保存的值。
 */
public final class SecretStore {

    private static final Logger logger = LoggerFactory.getLogger(SecretStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PREFIX = "enc:v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private SecretStore() {}

    public static File secretsFile(File configFile) {
        return sibling(configFile, ".secrets.json");
    }

    public static File keyFile(File configFile) {
        return sibling(configFile, ".secrets.key");
    }

    private static File sibling(File configFile, String suffix) {
        File absolute = configFile.getAbsoluteFile();
        String name = absolute.getName();
        if (name.endsWith(".json")) {
            name = name.substring(0, name.length() - 5);
        }
        return new File(absolute.getParentFile(), name + suffix);
    }

    public static Map<String, String> load(File configFile) {
        Map<String, String> result = new LinkedHashMap<>();
        File file = secretsFile(configFile);
        if (file == null || !file.isFile()) {
            return result;
        }
        try {
            Map<String, String> encrypted = MAPPER.readValue(file,
                    new TypeReference<Map<String, String>>() {});
            if (encrypted == null || encrypted.isEmpty()) {
                return result;
            }
            byte[] key = loadKey(configFile, false);
            if (key == null) {
                logger.warn("[SecretStore] Key file missing, cannot decrypt {}", file.getAbsolutePath());
                return result;
            }
            for (Map.Entry<String, String> entry : encrypted.entrySet()) {
                String value = entry.getValue();
                if (value == null || value.isEmpty()) {
                    continue;
                }
                result.put(entry.getKey(), decrypt(value, key));
            }
        } catch (Exception e) {
            logger.warn("[SecretStore] Failed to load secrets from {}: {}", file.getAbsolutePath(), e.getMessage());
        }
        return result;
    }

    public static void save(File configFile, Map<String, String> secrets) {
        File file = secretsFile(configFile);
        try {
            Map<String, String> filtered = new LinkedHashMap<>();
            if (secrets != null) {
                for (Map.Entry<String, String> entry : secrets.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                        filtered.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (filtered.isEmpty()) {
                Files.deleteIfExists(file.toPath());
                Files.deleteIfExists(keyFile(configFile).toPath());
                return;
            }
            byte[] key = loadKey(configFile, true);
            Map<String, String> encrypted = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : filtered.entrySet()) {
                encrypted.put(entry.getKey(), encrypt(entry.getValue(), key));
            }
            writeJson(file, encrypted);
            restrictPermissions(file.toPath());
        } catch (Exception e) {
            logger.warn("[SecretStore] Failed to save secrets: {}", e.getMessage());
        }
    }

    private static byte[] loadKey(File configFile, boolean create) throws Exception {
        File keyFile = keyFile(configFile);
        if (keyFile.isFile()) {
            String text = new String(Files.readAllBytes(keyFile.toPath()), StandardCharsets.UTF_8).trim();
            byte[] key = Base64.getDecoder().decode(text);
            if (key.length == KEY_BYTES) {
                return key;
            }
            logger.warn("[SecretStore] Invalid key length in {}, regenerating", keyFile.getAbsolutePath());
        }
        if (!create) {
            return null;
        }
        byte[] key = new byte[KEY_BYTES];
        RANDOM.nextBytes(key);
        File parent = keyFile.getParentFile();
        if (parent != null && !parent.exists()) {
            Files.createDirectories(parent.toPath());
        }
        Files.write(keyFile.toPath(), Base64.getEncoder().encodeToString(key).getBytes(StandardCharsets.UTF_8));
        restrictPermissions(keyFile.toPath());
        return key;
    }

    private static void writeJson(File file, Map<String, String> values) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            Files.createDirectories(parent.toPath());
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(file, values);
    }

    private static void restrictPermissions(Path path) {
        try {
            if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
            }
        } catch (Exception ignored) {
            // Windows 等非 POSIX 文件系统不支持该权限设置
        }
    }

    private static String encrypt(String plain, byte[] key) throws Exception {
        byte[] iv = new byte[IV_LENGTH];
        RANDOM.nextBytes(iv);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + cipherText.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(cipherText, 0, out, iv.length, cipherText.length);
        return PREFIX + Base64.getEncoder().encodeToString(out);
    }

    private static String decrypt(String stored, byte[] key) throws Exception {
        if (!stored.startsWith(PREFIX)) {
            // 兼容历史明文值
            return stored;
        }
        byte[] data = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
        if (data.length <= IV_LENGTH) {
            throw new IllegalArgumentException("invalid cipher text");
        }
        byte[] iv = new byte[IV_LENGTH];
        byte[] cipherText = new byte[data.length - IV_LENGTH];
        System.arraycopy(data, 0, iv, 0, IV_LENGTH);
        System.arraycopy(data, IV_LENGTH, cipherText, 0, cipherText.length);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
    }
}
