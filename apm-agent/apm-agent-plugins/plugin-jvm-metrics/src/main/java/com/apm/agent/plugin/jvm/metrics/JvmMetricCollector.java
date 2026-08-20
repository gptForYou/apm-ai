package com.apm.agent.plugin.jvm.metrics;

import com.apm.protocol.metric.Metric;
import com.apm.protocol.metric.MetricReport;
import com.apm.protocol.metric.MetricTag;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.CompilationMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JVM 指标采集器 —— 通过 JMX 采集参考 SkyWalking 的完整指标集：
 * CPU、堆/非堆内存(init/max/used/committed)、内存池、GC、线程(含状态分布)、类加载、
 * JIT 编译、uptime、OS 物理内存/交换、系统负载、磁盘(容量+吞吐)、网络收发吞吐。
 * <p>
 * 网络与磁盘 IO 吞吐按平台分派：Linux 读 /proc（diskstats、net/dev），
 * macOS 调用系统命令（iostat、netstat -ib）；Windows 下自动跳过该维度。
 */
public final class JvmMetricCollector {

    private JvmMetricCollector() {
    }

    private static final Map<String, long[]> NET_STATE = new ConcurrentHashMap<>();
    private static volatile long NET_LAST_TS = 0L;

    private static final Map<String, long[]> DISK_IO_STATE = new ConcurrentHashMap<>();
    private static volatile long DISK_IO_LAST_TS = 0L;

    private static final String OS_NAME = System.getProperty("os.name", "").toLowerCase();
    private static final boolean IS_LINUX = OS_NAME.contains("linux");
    private static final boolean IS_MAC = OS_NAME.contains("mac");

    /**
     * 采集当前 JVM 指标，生成一次上报报文。
     */
    public static MetricReport collect(String serviceName, String serviceInstance) {
        MetricReport.Builder report = MetricReport.newBuilder()
                .setServiceName(serviceName)
                .setServiceInstance(serviceInstance)
                .setTimestamp(System.currentTimeMillis());

        try { collectCpu(report); } catch (Throwable ignored) { }
        try { collectMemory(report); } catch (Throwable ignored) { }
        try { collectMemoryPools(report); } catch (Throwable ignored) { }
        try { collectGc(report); } catch (Throwable ignored) { }
        try { collectThread(report); } catch (Throwable ignored) { }
        try { collectClassLoading(report); } catch (Throwable ignored) { }
        try { collectJit(report); } catch (Throwable ignored) { }
        try { collectRuntime(report); } catch (Throwable ignored) { }
        try { collectOs(report); } catch (Throwable ignored) { }
        try { collectDisk(report); } catch (Throwable ignored) { }
        try { collectDiskIo(report); } catch (Throwable ignored) { }
        try { collectNetwork(report); } catch (Throwable ignored) { }

        return report.build();
    }

    private static void collectCpu(MetricReport.Builder report) {
        java.lang.management.OperatingSystemMXBean base = ManagementFactory.getOperatingSystemMXBean();
        double processCpuLoad = -1;
        double systemCpuLoad = -1;
        int availableProcessors = base.getAvailableProcessors();
        long processCpuTime = -1;
        if (base instanceof com.sun.management.OperatingSystemMXBean) {
            com.sun.management.OperatingSystemMXBean sun = (com.sun.management.OperatingSystemMXBean) base;
            processCpuLoad = sun.getProcessCpuLoad();
            systemCpuLoad = sun.getSystemCpuLoad();
            processCpuTime = sun.getProcessCpuTime();
        }
        addValue(report, "jvm.cpu.usage", processCpuLoad >= 0 ? processCpuLoad * 100 : -1);
        addValue(report, "jvm.cpu.system", systemCpuLoad >= 0 ? systemCpuLoad * 100 : -1);
        addValue(report, "jvm.cpu.processors", availableProcessors);
        addValue(report, "jvm.cpu.process_time", processCpuTime >= 0 ? processCpuTime : -1);
        // SkyWalking 还对每个处理器核单独上报 usage_percent_core_num
        addValue(report, "jvm.cpu.usage_percent_core_num", 
                processCpuLoad >= 0 ? processCpuLoad * 100 * availableProcessors : -1);
    }

    private static void collectMemory(MetricReport.Builder report) {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memory.getHeapMemoryUsage();
        MemoryUsage nonHeap = memory.getNonHeapMemoryUsage();
        addMemoryGroup(report, "heap", heap, false);
        addMemoryGroup(report, "nonheap", nonHeap, true);
    }

    private static void addMemoryGroup(MetricReport.Builder report, String group, MemoryUsage usage, boolean isNonHeap) {
        addValue(report, "jvm.memory." + group + ".init", usage.getInit() >= 0 ? usage.getInit() : -1);
        addValue(report, "jvm.memory." + group + ".max", usage.getMax() >= 0 ? usage.getMax() : -1);
        addValue(report, "jvm.memory." + group + ".used", usage.getUsed() >= 0 ? usage.getUsed() : -1);
        addValue(report, "jvm.memory." + group + ".committed", usage.getCommitted() >= 0 ? usage.getCommitted() : -1);
        if (!isNonHeap && usage.getMax() > 0) {
            addValue(report, "jvm.memory." + group + ".used_percent", usage.getUsed() * 100.0 / usage.getMax());
        }
    }

    private static void collectMemoryPools(MetricReport.Builder report) {
        List<MemoryPoolMXBean> pools = ManagementFactory.getMemoryPoolMXBeans();
        for (MemoryPoolMXBean pool : pools) {
            MemoryUsage usage = pool.getUsage();
            if (usage == null) {
                continue;
            }
            String poolName = pool.getName();
            addValue(report, "jvm.memory.pool.init", usage.getInit() >= 0 ? usage.getInit() : -1, tag("pool", poolName));
            addValue(report, "jvm.memory.pool.max", usage.getMax() >= 0 ? usage.getMax() : -1, tag("pool", poolName));
            addValue(report, "jvm.memory.pool.used", usage.getUsed() >= 0 ? usage.getUsed() : -1, tag("pool", poolName));
            addValue(report, "jvm.memory.pool.committed", usage.getCommitted() >= 0 ? usage.getCommitted() : -1, tag("pool", poolName));
        }
    }

    private static void collectGc(MetricReport.Builder report) {
        List<GarbageCollectorMXBean> beans = ManagementFactory.getGarbageCollectorMXBeans();
        for (GarbageCollectorMXBean gc : beans) {
            String name = gc.getName();
            addValue(report, "jvm.gc.count", gc.getCollectionCount(), tag("gc_name", name));
            addValue(report, "jvm.gc.time", gc.getCollectionTime(), tag("gc_name", name));
        }
    }

    private static void collectThread(MetricReport.Builder report) {
        ThreadMXBean thread = ManagementFactory.getThreadMXBean();
        addValue(report, "jvm.thread.live", thread.getThreadCount());
        addValue(report, "jvm.thread.daemon", thread.getDaemonThreadCount());
        addValue(report, "jvm.thread.peak", thread.getPeakThreadCount());
        addValue(report, "jvm.thread.total_started", thread.getTotalStartedThreadCount());
        // SkyWalking ThreadProvider 额外上报线程状态分布
        try {
            long[] ids = thread.getAllThreadIds();
            ThreadInfo[] infos = thread.getThreadInfo(ids, 0);
            Map<Thread.State, Integer> stateCount = new HashMap<>();
            if (infos != null) {
                for (ThreadInfo info : infos) {
                    if (info == null) {
                        continue;
                    }
                    stateCount.merge(info.getThreadState(), 1, Integer::sum);
                }
            }
            for (Thread.State state : Thread.State.values()) {
                int count = stateCount.getOrDefault(state, 0);
                addValue(report, "jvm.thread.state", count, tag("state", state.name()));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void collectClassLoading(MetricReport.Builder report) {
        ClassLoadingMXBean cl = ManagementFactory.getClassLoadingMXBean();
        addValue(report, "jvm.class.loaded", cl.getLoadedClassCount());
        addValue(report, "jvm.class.total_loaded", cl.getTotalLoadedClassCount());
        addValue(report, "jvm.class.total_unloaded", cl.getUnloadedClassCount());
        if (cl.getTotalLoadedClassCount() > 0) {
            addValue(report, "jvm.class.unloaded_percent",
                    cl.getUnloadedClassCount() * 100.0 / cl.getTotalLoadedClassCount());
        }
    }

    private static void collectJit(MetricReport.Builder report) {
        CompilationMXBean compilation = ManagementFactory.getCompilationMXBean();
        addValue(report, "jvm.jit.compile_time", compilation.getTotalCompilationTime());
    }

    private static void collectRuntime(MetricReport.Builder report) {
        RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
        addValue(report, "jvm.uptime", runtime.getUptime());
        addValue(report, "jvm.start_time", runtime.getStartTime());
    }

    private static void collectOs(MetricReport.Builder report) {
        if (!(ManagementFactory.getOperatingSystemMXBean()
                instanceof com.sun.management.OperatingSystemMXBean)) {
            return;
        }
        com.sun.management.OperatingSystemMXBean os =
                (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

        addValue(report, "jvm.os.total_physical_memory", os.getTotalPhysicalMemorySize());
        addValue(report, "jvm.os.free_physical_memory", os.getFreePhysicalMemorySize());
        addValue(report, "jvm.os.committed_virtual_memory", os.getCommittedVirtualMemorySize());

        long totalSwap = os.getTotalSwapSpaceSize();
        long freeSwap = os.getFreeSwapSpaceSize();
        addValue(report, "jvm.os.total_swap", totalSwap);
        addValue(report, "jvm.os.free_swap", freeSwap);
        if (totalSwap > 0) {
            addValue(report, "jvm.os.swap_usage", (totalSwap - freeSwap) * 100.0 / totalSwap);
        }

        double systemLoadAverage = os.getSystemLoadAverage();
        addValue(report, "jvm.os.system_load", systemLoadAverage >= 0 ? systemLoadAverage : -1);
    }

    /**
     * 磁盘容量（跨平台，File.listRoots 在 Windows/Linux 均可用）。
     */
    private static void collectDisk(MetricReport.Builder report) {
        File[] roots = File.listRoots();
        if (roots == null) {
            return;
        }
        for (File root : roots) {
            String name = root.getPath().replace('\\', '/');
            long total = root.getTotalSpace();
            long usable = root.getUsableSpace();
            long used = total - usable;
            addValue(report, "jvm.disk.total", total, tag("disk_name", name));
            addValue(report, "jvm.disk.used", used, tag("disk_name", name));
            if (total > 0) {
                addValue(report, "jvm.disk.usage", (used * 100.0) / total, tag("disk_name", name));
            }
        }
    }

    /**
     * 磁盘读写吞吐 —— 按 OS 分派采集，两次采样差值 / 时间窗得出每秒字节数。
     */
    private static void collectDiskIo(MetricReport.Builder report) {
        if (IS_LINUX) {
            collectDiskIoLinux(report);
        } else if (IS_MAC) {
            collectDiskIoMac(report);
        }
    }

    private static void collectDiskIoLinux(MetricReport.Builder report) {
        File stats = new File("/proc/diskstats");
        if (!stats.exists()) {
            return;
        }
        long now = System.currentTimeMillis();
        Map<String, long[]> current = readDiskStats(stats);
        if (current == null) {
            return;
        }
        long window = now - DISK_IO_LAST_TS;
        for (Map.Entry<String, long[]> entry : current.entrySet()) {
            long[] cur = entry.getValue();
            long[] prev = DISK_IO_STATE.get(entry.getKey());
            if (prev != null && DISK_IO_LAST_TS > 0 && window > 0) {
                long readDelta = Math.max(0, cur[0] - prev[0]);
                long writeDelta = Math.max(0, cur[1] - prev[1]);
                addValue(report, "jvm.disk.read_throughput", readDelta * 1000.0 / window, tag("disk_name", entry.getKey()));
                addValue(report, "jvm.disk.write_throughput", writeDelta * 1000.0 / window, tag("disk_name", entry.getKey()));
            }
            DISK_IO_STATE.put(entry.getKey(), cur);
        }
        DISK_IO_LAST_TS = now;
    }

    /**
     * macOS 磁盘吞吐 —— iostat 只给出各盘总吞吐（KB/t xfrs MB，MB 为十进制 MB/s），
     * 无法区分读/写，故将总吞吐同时报为读与写两个指标，保证前端图表有数据。
     * 每次调用 iostat -d -I 1 2，最后一行为采样窗口增量，直接作为吞吐上报。
     */
    private static void collectDiskIoMac(MetricReport.Builder report) {
        Map<String, Long> throughput = readIostat();
        if (throughput == null) {
            return;
        }
        for (Map.Entry<String, Long> entry : throughput.entrySet()) {
            String name = entry.getKey();
            double mbPerSec = entry.getValue();
            // iostat 的 MB 为 10^6 字节
            double bytesPerSec = mbPerSec * 1000000.0;
            addValue(report, "jvm.disk.read_throughput", bytesPerSec, tag("disk_name", name));
            addValue(report, "jvm.disk.write_throughput", bytesPerSec, tag("disk_name", name));
        }
    }

    /**
     * 执行 {@code iostat -d -I 1 2}，返回 {@code diskName -> MB/s}。
     * 解析失败或无数据返回 null。
     */
    private static Map<String, Long> readIostat() {
        try {
            Process process = new ProcessBuilder("iostat", "-d", "-I", "1", "2").start();
            List<String> lines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String t = line.trim();
                    if (!t.isEmpty()) {
                        lines.add(t);
                    }
                }
            }
            process.waitFor();
            if (lines.size() < 2) {
                return null;
            }
            // 首行为盘名列表（可能多个盘：disk0 disk1 ...）
            String[] disks = lines.get(0).split("\\s+");
            if (disks.length == 0) {
                return null;
            }
            // 最后一行是采样窗口增量，每盘 3 列：KB/t xfrs MB
            String[] vals = lines.get(lines.size() - 1).split("\\s+");
            Map<String, Long> result = new HashMap<>();
            for (int i = 0; i < disks.length; i++) {
                int mbIdx = i * 3 + 2;
                if (vals.length > mbIdx) {
                    try {
                        result.put(disks[i], (long) Double.parseDouble(vals[mbIdx]));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return result.isEmpty() ? null : result;
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, long[]> readDiskStats(File stats) {
        // 字段: major minor name reads merged sectors_read ... writes merged sectors_write ...
        Map<String, long[]> result = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(stats))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 14) {
                    continue;
                }
                long sectorsRead = Long.parseLong(parts[5]);   // 已读扇区
                long sectorsWrite = Long.parseLong(parts[9]);  // 已写扇区
                result.put(parts[2], new long[]{sectorsRead * 512L, sectorsWrite * 512L});
            }
        } catch (Exception e) {
            return null;
        }
        return result;
    }

    /**
     * 网络收发吞吐 —— 按 OS 分派采集，两次采样差值 / 时间窗得出每秒字节数。
     */
    private static void collectNetwork(MetricReport.Builder report) {
        if (IS_LINUX) {
            collectNetworkLinux(report);
        } else if (IS_MAC) {
            collectNetworkMac(report);
        }
    }

    private static void collectNetworkLinux(MetricReport.Builder report) {
        File dev = new File("/proc/net/dev");
        if (!dev.exists()) {
            return;
        }
        long now = System.currentTimeMillis();
        Map<String, long[]> current = readNetDev(dev);
        if (current == null) {
            return;
        }
        long window = now - NET_LAST_TS;
        for (Map.Entry<String, long[]> entry : current.entrySet()) {
            long[] cur = entry.getValue();
            long[] prev = NET_STATE.get(entry.getKey());
            if (prev != null && NET_LAST_TS > 0 && window > 0) {
                long recvDelta = Math.max(0, cur[0] - prev[0]);
                long sendDelta = Math.max(0, cur[1] - prev[1]);
                addValue(report, "jvm.network.receive_throughput", recvDelta * 1000.0 / window, tag("nic", entry.getKey()));
                addValue(report, "jvm.network.send_throughput", sendDelta * 1000.0 / window, tag("nic", entry.getKey()));
            }
            NET_STATE.put(entry.getKey(), cur);
        }
        NET_LAST_TS = now;
    }

    /**
     * macOS 网络吞吐 —— 解析 {@code netstat -ib} 各网卡累计收发字节，两次采样差值得出每秒吞吐。
     */
    private static void collectNetworkMac(MetricReport.Builder report) {
        long now = System.currentTimeMillis();
        Map<String, long[]> current = readNetDevMac();
        if (current == null) {
            return;
        }
        long window = now - NET_LAST_TS;
        for (Map.Entry<String, long[]> entry : current.entrySet()) {
            long[] cur = entry.getValue();
            long[] prev = NET_STATE.get(entry.getKey());
            if (prev != null && cur[0] >= prev[0] && cur[1] >= prev[1] && NET_LAST_TS > 0 && window > 0) {
                long recvDelta = Math.max(0, cur[0] - prev[0]);
                long sendDelta = Math.max(0, cur[1] - prev[1]);
                addValue(report, "jvm.network.receive_throughput", recvDelta * 1000.0 / window, tag("nic", entry.getKey()));
                addValue(report, "jvm.network.send_throughput", sendDelta * 1000.0 / window, tag("nic", entry.getKey()));
            }
            NET_STATE.put(entry.getKey(), cur);
        }
        NET_LAST_TS = now;
    }

    /**
     * 执行 {@code netstat -ib}，返回 {@code nicName -> (接收字节, 发送字节)}。
     * 仅解析 &lt;Link#N&gt; 行（含硬网卡与虚拟网卡），IP 行跳过防重复计数。
     */
    private static Map<String, long[]> readNetDevMac() {
        try {
            Process process = new ProcessBuilder("netstat", "-ib").start();
            Map<String, long[]> result = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("Name") || t.startsWith("Mtu")) {
                        continue;
                    }
                    int linkIdx = t.indexOf("<Link#");
                    if (linkIdx < 0) {
                        continue;
                    }
                    String[] parts = t.split("\\s+");
                    // Link 行 Address 为空，split 后各列左移：
                    // Name(0) Mtu(1) Network(2) Ipkts(3) Ierrs(4) Ibytes(5) Opkts(6) Oerrs(7) Obytes(8) Coll(9)
                    if (parts.length < 10) {
                        continue;
                    }
                    try {
                        long ibytes = Long.parseLong(parts[5]); // 接收字节
                        long obytes = Long.parseLong(parts[8]); // 发送字节
                        result.put(parts[0], new long[]{ibytes, obytes});
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            process.waitFor();
            return result.isEmpty() ? null : result;
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, long[]> readNetDev(File dev) {
        Map<String, long[]> result = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(dev))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String name = line.substring(0, colon).trim();
                String[] nums = line.substring(colon + 1).trim().split("\\s+");
                if (nums.length < 9) {
                    continue;
                }
                long rxBytes = Long.parseLong(nums[0]);  // 接收字节
                long txBytes = Long.parseLong(nums[8]);  // 发送字节
                result.put(name, new long[]{rxBytes, txBytes});
            }
        } catch (Exception e) {
            return null;
        }
        return result;
    }

    private static MetricTag tag(String key, String value) {
        return MetricTag.newBuilder().setKey(key).setValue(value).build();
    }

    private static void addValue(MetricReport.Builder report, String name, double value, MetricTag... tags) {
        Metric.Builder metric = Metric.newBuilder().setName(name).setValue(value);
        for (MetricTag tag : tags) {
            metric.addTags(tag);
        }
        report.addMetrics(metric.build());
    }
}