package com.apm.agent.arthas;

import com.apm.agent.config.AgentConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Enumeration;
import java.util.concurrent.TimeUnit;

/**
 * 在 Agent 启动时自动拉起 Arthas（独立 arthas-boot 进程，attach 本 JVM），
 * 启动其 Http API（默认 :8563），成功后把地址随 Trace 上报 Server。
 * <p>
 * 与手动 `java -jar arthas-boot.jar` 等价，故不要求业务 JVM 自带 tools.jar；
 * 独立进程用 JDK 运行（见 {@link #resolveJava()}）。
 */
public class ArthasStarter {

    private static final Logger logger = LoggerFactory.getLogger(ArthasStarter.class);

    private final AgentConfig config;
    private volatile String httpUrl;
    private volatile Process process;

    public ArthasStarter(AgentConfig config) {
        this.config = config;
    }

    public void start() {
        if (!config.isArthasEnabled()) {
            return;
        }
        Thread t = new Thread(this::attach, "apm-arthas-boot");
        t.setDaemon(true);
        t.start();
    }

    public String getHttpUrl() {
        return httpUrl;
    }

    private void attach() {
        try {
            File bootJar = locateBootJar();
            if (bootJar == null) {
                logger.warn("[APM-Arthas] 未找到 arthas-boot.jar，无法自attach。请配置 apm.agent.arthas.home");
                return;
            }
            String javaExe = resolveJava();
            String pid = currentPid();
            String port = String.valueOf(config.getArthasPort());
            String appName = config.getServiceName();
            // 自动探测本机局域网 IP：Arthas 服务端绑定到该地址，并把该地址上报 Server，
            // 使跨机部署时 Server 无需配置 targets 即可回连本实例的 Arthas Http API
            String targetIp = detectLocalIp();

            logger.info("[APM-Arthas] 拉起 arthas-boot attach pid={}, port={}, app={}, targetIp={}",
                    pid, port, appName, targetIp);
            ProcessBuilder pb = new ProcessBuilder(
                    javaExe, "-jar", bootJar.getAbsolutePath(),
                    "--attach-only",
                    "--telnet-port", String.valueOf(config.getArthasTelnetPort()),
                    "--http-port", port,
                    "--app-name", appName,
                    "--target-ip", targetIp,
                    pid);
            pb.redirectErrorStream(true);
            File outLog = new File(System.getProperty("java.io.tmpdir"), "apm-arthas-boot.log");
            pb.redirectOutput(outLog);
            process = pb.start();

            // --attach-only 模式下 arthas-boot attach 完成后即退出（http server 存活于目标 JVM）
            boolean alive = process.waitFor(10, TimeUnit.SECONDS);
            if (alive) {
                process.destroyForcibly();
                logger.warn("[APM-Arthas] arthas-boot 未在 10s 内退出，强制终止。日志: {}", outLog);
            }

            String url = "http://" + targetIp + ":" + config.getArthasPort();
            if (waitHttpReady(url, 15000)) {
                httpUrl = url;
                logger.info("[APM-Arthas] Arthas Http API 就绪: {}", httpUrl);
            } else {
                logger.warn("[APM-Arthas] Arthas Http API {} 未就绪（可能 attach 失败或端口冲突）。日志: {}", url, outLog.getAbsolutePath());
                retryReady(url);
            }
        } catch (Throwable e) {
            logger.warn("[APM-Arthas] 自attach 异常: {}", e.toString());
        }
    }

    /**
     * 后台补偿探测：attach 较慢（如 JDK17 attach JDK8）时 arthas 服务起得晚，
     * 初次就绪窗口过后继续探测，成功后上报 Http API 地址。
     */
    private void retryReady(String url) {
        Thread t = new Thread(() -> {
            for (int i = 0; i < 10 && httpUrl == null; i++) {
                try {
                    TimeUnit.SECONDS.sleep(10);
                } catch (InterruptedException e) {
                    return;
                }
                if (waitHttpReady(url, 2000)) {
                    httpUrl = url;
                    logger.info("[APM-Arthas] Arthas Http API 就绪(补偿探测): {}", httpUrl);
                    return;
                }
            }
            if (httpUrl == null) {
                logger.warn("[APM-Arthas] Arthas Http API {} 补偿探测仍失败，可能未自attach 成功", url);
            }
        }, "apm-arthas-ready");
        t.setDaemon(true);
        t.start();
    }

    private File locateBootJar() {
        String home = config.getArthasHome();
        if (home != null && !home.trim().isEmpty()) {
            File f = new File(home, "arthas-boot.jar");
            if (f.exists()) {
                return f;
            }
            logger.warn("[APM-Arthas] {} 下无 arthas-boot.jar，尝试 classpath 资源", home);
        }
        // 尝试从 classpath 资源导出
        try (InputStream is = ArthasStarter.class.getClassLoader().getResourceAsStream("arthas/arthas-boot.jar")) {
            if (is == null) {
                return null;
            }
            File tmp = new File(System.getProperty("java.io.tmpdir"), "apm-arthas-boot.jar");
            try (OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    os.write(buf, 0, n);
                }
            }
            return tmp;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析用于运行 arthas-boot 的 java 可执行文件。
     * 优先级：配置 apm.agent.arthas.java > 环境变量 JAVA_HOME > 当前 java.home。
     */
    private String resolveJava() {
        String configured = config.getArthasJava();
        if (configured != null && !configured.trim().isEmpty()) {
            File f = new File(configured.trim());
            if (f.isFile()) {
                return f.getAbsolutePath();
            }
        }
        String javaHomeEnv = System.getenv("JAVA_HOME");
        if (javaHomeEnv != null && !javaHomeEnv.trim().isEmpty()) {
            String candidate = new File(new File(javaHomeEnv.trim(), "bin"), "java.exe").getPath();
            if (new File(candidate).isFile()) {
                return candidate;
            }
        }
        String javaHomeProp = System.getProperty("java.home");
        File jdkHome = new File(javaHomeProp);
        String candidate = new File(new File(jdkHome, "bin"), "java.exe").getPath();
        if (new File(candidate).isFile()) {
            return candidate;
        }
        return "java";
    }

    private String currentPid() {
        String name = ManagementFactory.getRuntimeMXBean().getName();
        int idx = name.indexOf('@');
        return idx > 0 ? name.substring(0, idx) : name;
    }

    /**
     * 探测本机局域网 IPv4 地址（取第一个非回环、非链路本地地址）；
     * 探测失败时回退 127.0.0.1，保证单机部署行为不变。
     */
    private String detectLocalIp() {
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address
                            && !addr.isLoopbackAddress()
                            && !addr.isLinkLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignore) {
        }
        return "127.0.0.1";
    }

    private boolean waitHttpReady(String url, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            String host;
            int port;
            try {
                java.net.URI uri = java.net.URI.create(url);
                host = uri.getHost();
                port = uri.getPort();
            } catch (Exception e) {
                return false;
            }
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 1000);
                return true;
            } catch (Exception ignore) {
                try {
                    TimeUnit.MILLISECONDS.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
