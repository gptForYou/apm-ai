package com.apm.agent.plugin.jvm.metrics;

import com.apm.protocol.metric.Metric;
import com.apm.protocol.metric.MetricReport;
import com.apm.protocol.metric.MetricTag;

import java.io.File;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadMXBean;
import java.util.List;

/**
 * JVM 指标采集器 —— 通过 JMX 采集 CPU / 堆内存 / 内存池 / GC / 线程 / 类加载 / 磁盘，
 * 组装成 {@link MetricReport} 上报。指标命名参考 SkyWalking。
 */
public final class JvmMetricCollector {

    private JvmMetricCollector() {
    }

    /**
     * 采集当前 JVM 指标，生成一次上报报文。
     */
    public static MetricReport collect(String serviceName, String serviceInstance) {
        MetricReport.Builder report = MetricReport.newBuilder()
                .setServiceName(serviceName)
                .setServiceInstance(serviceInstance)
                .setTimestamp(System.currentTimeMillis());

        try {
            collectCpu(report);
        } catch (Throwable ignored) {
        }
        try {
            collectMemory(report);
        } catch (Throwable ignored) {
        }
        try {
            collectMemoryPools(report);
        } catch (Throwable ignored) {
        }
        try {
            collectGc(report);
        } catch (Throwable ignored) {
        }
        try {
            collectThread(report);
        } catch (Throwable ignored) {
        }
        try {
            collectClassLoading(report);
        } catch (Throwable ignored) {
        }
        try {
            collectDisk(report);
        } catch (Throwable ignored) {
        }

        return report.build();
    }

    private static void collectCpu(MetricReport.Builder report) {
        try {
            java.lang.management.OperatingSystemMXBean base = ManagementFactory.getOperatingSystemMXBean();
            double processCpuLoad = -1;
            double systemCpuLoad = -1;
            int availableProcessors = base.getAvailableProcessors();
            if (base instanceof com.sun.management.OperatingSystemMXBean) {
                com.sun.management.OperatingSystemMXBean sun = (com.sun.management.OperatingSystemMXBean) base;
                processCpuLoad = sun.getProcessCpuLoad();
                systemCpuLoad = sun.getSystemCpuLoad();
            }
            addValue(report, "jvm.cpu.usage", processCpuLoad >= 0 ? processCpuLoad * 100 : -1);
            addValue(report, "jvm.cpu.system", systemCpuLoad >= 0 ? systemCpuLoad * 100 : -1);
            addValue(report, "jvm.cpu.processors", availableProcessors);
        } catch (Throwable t) {
            addValue(report, "jvm.cpu.usage", -1);
        }
    }

    private static void collectMemory(MetricReport.Builder report) {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memory.getHeapMemoryUsage();
        MemoryUsage nonHeap = memory.getNonHeapMemoryUsage();
        addMemoryGroup(report, "heap", heap);
        addMemoryGroup(report, "nonheap", nonHeap);
    }

    private static void addMemoryGroup(MetricReport.Builder report, String group, MemoryUsage usage) {
        addValue(report, "jvm.memory." + group + ".init", usage.getInit() >= 0 ? usage.getInit() : -1);
        addValue(report, "jvm.memory." + group + ".max", usage.getMax() >= 0 ? usage.getMax() : -1);
        addValue(report, "jvm.memory." + group + ".used", usage.getUsed() >= 0 ? usage.getUsed() : -1);
        addValue(report, "jvm.memory." + group + ".committed", usage.getCommitted() >= 0 ? usage.getCommitted() : -1);
    }

    private static void collectMemoryPools(MetricReport.Builder report) {
        List<MemoryPoolMXBean> pools = ManagementFactory.getMemoryPoolMXBeans();
        for (MemoryPoolMXBean pool : pools) {
            MemoryUsage usage = pool.getUsage();
            if (usage == null) {
                continue;
            }
            String poolName = pool.getName();
            addValue(report, "jvm.memory.pool.used", usage.getUsed(), tag("pool", poolName));
            addValue(report, "jvm.memory.pool.max", usage.getMax() >= 0 ? usage.getMax() : -1, tag("pool", poolName));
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
    }

    private static void collectClassLoading(MetricReport.Builder report) {
        ClassLoadingMXBean cl = ManagementFactory.getClassLoadingMXBean();
        addValue(report, "jvm.class.loaded", cl.getLoadedClassCount());
        addValue(report, "jvm.class.total_loaded", cl.getTotalLoadedClassCount());
        addValue(report, "jvm.class.unloaded", cl.getUnloadedClassCount());
    }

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
