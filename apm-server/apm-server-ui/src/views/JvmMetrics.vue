<template>
  <div>
    <div class="jvm-head">
      <div>
        <h2 class="jvm-title">JVM 监控</h2>
        <span class="jvm-sub">实时 JVM 运行指标 · 参考 SkyWalking 实现</span>
      </div>
    </div>

    <a-card :bordered="false" class="query-card">
      <div class="filter-bar">
        <span class="filter-label">服务：</span>
        <a-select
          v-model:value="serviceName"
          style="width: 220px"
          placeholder="选择服务"
          allow-clear
          :loading="servicesLoading"
          @change="loadAll"
        >
          <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
        </a-select>

        <span class="filter-label" style="margin-left: 20px">时间范围：</span>
        <a-select v-model:value="timeRange" style="width: 160px" @change="loadAll">
          <a-select-option :value="300000">最近 5 分钟</a-select-option>
          <a-select-option :value="900000">最近 15 分钟</a-select-option>
          <a-select-option :value="3600000">最近 1 小时</a-select-option>
          <a-select-option :value="86400000">最近 24 小时</a-select-option>
        </a-select>

        <a-button type="primary" ghost style="margin-left: 20px" @click="loadAll">
          <i class="fas fa-sync-alt" style="margin-right: 6px"></i>刷新
        </a-button>
        <span style="color: #8b949e; font-size: 12px; margin-left: 12px" v-if="lastUpdated">
          更新于 {{ lastUpdated }}
        </span>
      </div>
    </a-card>

    <!-- 统计卡片 -->
    <a-row :gutter="16" style="margin-top: 16px">
      <a-col :xs="12" :sm="8" :md="6" :lg="4" v-for="card in statCards" :key="card.title">
        <a-card :bordered="false" class="stat-card">
          <div class="stat-title">{{ card.title }}</div>
          <div class="stat-value" :style="{ color: card.color }">
            {{ card.display }}
          </div>
          <div class="stat-sub">{{ card.sub }}</div>
        </a-card>
      </a-col>
    </a-row>

    <!-- 图表 -->
    <a-row :gutter="16" style="margin-top: 16px">
      <a-col :xs="24" :md="12" v-for="chart in charts" :key="chart.id">
        <a-card :bordered="false" class="chart-card">
          <div class="chart-head">
            <span class="chart-title">{{ chart.title }}</span>
            <span class="chart-sub">{{ chart.sub }}</span>
          </div>
          <div :id="chart.id" class="chart-box"></div>
        </a-card>
      </a-col>
    </a-row>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import * as echarts from 'echarts'
import axios from 'axios'

const services = ref([])
const serviceName = ref('')
const servicesLoading = ref(false)
const timeRange = ref(3600000)
const lastUpdated = ref('')
const allMetrics = ref([])

const CHARTS_CONFIG = [
  { id: 'cpu', title: 'CPU 使用率', sub: '%', color: '#00d2ff' },
  { id: 'heap', title: '堆内存 (Heap)', sub: 'MB', color: '#00e676' },
  { id: 'nonheap', title: '非堆内存 (Non-Heap)', sub: 'MB', color: '#ffb74d' },
  { id: 'gc', title: 'GC 次数 / 时间', sub: '', color: '#7c4dff' },
  { id: 'thread', title: '线程', sub: '个', color: '#448aff' },
  { id: 'class', title: '类加载', sub: '个', color: '#ff7ab6' },
  { id: 'disk', title: '磁盘使用', sub: '%', color: '#ff5252' },
  { id: 'mempool', title: '内存池 (Memory Pool)', sub: 'MB', color: '#00b368' }
]

const statCards = ref([])

const fmtMB = (v) => (v / 1024 / 1024).toFixed(1)
const fmtGB = (v) => (v / 1024 / 1024 / 1024).toFixed(2)
const fmtPercent = (v) => (v >= 0 ? v.toFixed(1) + '%' : 'N/A')

const fetchServices = async () => {
  servicesLoading.value = true
  try {
    const res = await axios.get('/api/metrics/services')
    services.value = res.data || []
    if (services.value.length && !serviceName.value) {
      serviceName.value = services.value[0]
    }
  } catch (e) {
    console.error('Failed to load services:', e)
  } finally {
    servicesLoading.value = false
  }
}

const lastValue = (name, tagKey, tagValue) => {
  let items = allMetrics.value.filter(m => m.name === name)
  if (tagKey) {
    items = items.filter(m => m.tags && m.tags[tagKey] === tagValue)
    if (!items.length) {
      // 保险：取任意 tag
      items = allMetrics.value.filter(m => m.name === name)
    }
  }
  if (!items.length) return null
  items.sort((a, b) => a.timestamp - b.timestamp)
  return items[items.length - 1]
}

const gbDisplay = (v) => (v != null && v >= 0 ? fmtGB(v) + ' G' : 'N/A')

const loadAll = async () => {
  try {
    const end = Date.now()
    const start = end - timeRange.value
    const params = { start, end, limit: 5000 }
    if (serviceName.value) params.service = serviceName.value
    const res = await axios.get('/api/metrics', { params })
    allMetrics.value = res.data.metrics || []
    lastUpdated.value = new Date().toLocaleTimeString()

    renderStats()
    initChartsIfNeeded()
    renderCharts()
  } catch (e) {
    console.error('Failed to load metrics:', e)
  }
}

const renderStats = () => {
  const cpu = lastValue('jvm.cpu.usage')
  const heapUsed = lastValue('jvm.memory.heap.used')
  const heapMax = lastValue('jvm.memory.heap.max')
  const nonheapUsed = lastValue('jvm.memory.nonheap.used')
  const threadLive = lastValue('jvm.thread.live')
  const threadDaemon = lastValue('jvm.thread.daemon')
  const classLoaded = lastValue('jvm.class.loaded')
  const diskUsage = lastValue('jvm.disk.usage')

  const value = (v) => (v == null ? 'N/A' : v)

  statCards.value = [
    { title: 'CPU', display: cpu && cpu.value >= 0 ? cpu.value.toFixed(1) + '%' : 'N/A', sub: '进程使用率', color: '#00d2ff' },
    { title: '堆内存使用', display: heapUsed ? fmtGB(heapUsed.value) + ' G' : 'N/A', sub: heapMax ? '上限 ' + fmtGB(heapMax.value) + ' G' : '', color: '#00e676' },
    { title: '非堆内存', display: nonheapUsed ? fmtGB(nonheapUsed.value) + ' G' : 'N/A', sub: '已使用', color: '#ffb74d' },
    { title: '线程', display: threadLive ? Math.round(threadLive.value) : 'N/A', sub: threadDaemon ? '守护 ' + Math.round(threadDaemon.value) : '', color: '#448aff' },
    { title: '已加载类', display: classLoaded ? Math.round(classLoaded.value) : 'N/A', sub: 'class', color: '#ff7ab6' },
    { title: '磁盘使用', display: diskUsage && diskUsage.value >= 0 ? diskUsage.value.toFixed(1) + '%' : 'N/A', sub: '使用率', color: '#ff5252' }
  ]
}

const timeseries = (name, tagKey, tagValue) => {
  let items = allMetrics.value.filter(m => m.name === name)
  if (tagKey) {
    items = items.filter(m => m.tags && m.tags[tagKey] === tagValue)
  }
  items.sort((a, b) => a.timestamp - b.timestamp)
  return items.map(m => [m.timestamp, m.value])
}

const seriesOption = (name, color, unit, tagKey, tagValue) => {
  const data = timeseries(name, tagKey, tagValue)
  return {
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#1c2333',
      borderColor: '#30363d',
      textStyle: { color: '#e6edf3' },
      valueFormatter: (v) => `${v} ${unit}`
    },
    grid: { left: 60, right: 20, top: 30, bottom: 30 },
    xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
    yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
    series: [{
      name,
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { color, width: 2 },
      itemStyle: { color },
      areaStyle: { color: hexToRgba(color, 0.12) },
      data
    }],
    color: [color]
  }
}

const hexToRgba = (hex, alpha) => {
  const r = parseInt(hex.slice(1, 3), 16)
  const g = parseInt(hex.slice(3, 5), 16)
  const b = parseInt(hex.slice(5, 7), 16)
  return `rgba(${r},${g},${b},${alpha})`
}

const gbSeries = (data, color, name) => ({
  type: 'line',
  showSymbol: false,
  smooth: true,
  lineStyle: { color, width: 2 },
  itemStyle: { color },
  areaStyle: { color: hexToRgba(color, 0.12) },
  name,
  // 字节转 MB 展示在 MB 图中由调用方做
  data
})

const collectPools = () => {
  const poolMap = {}
  for (const m of allMetrics.value) {
    if (m.name === 'jvm.memory.pool.used' && m.tags && m.tags.pool) {
      if (!poolMap[m.tags.pool]) poolMap[m.tags.pool] = []
      poolMap[m.tags.pool].push([m.timestamp, m.value])
    }
  }
  return poolMap
}

const collectGc = () => {
  const gcMap = {}
  for (const m of allMetrics.value) {
    if (m.name === 'jvm.gc.count' && m.tags && m.tags.gc_name) {
      if (!gcMap[m.tags.gc_name]) gcMap[m.tags.gc_name] = []
      gcMap[m.tags.gc_name].push([m.timestamp, m.value])
    }
  }
  return gcMap
}

const renderCharts = () => {
  if (!document.getElementById('cpu')) return

  // CPU
  const cpuChart = echarts.getInstanceByDom(document.getElementById('cpu'))
  if (cpuChart) cpuChart.setOption(seriesOption('jvm.cpu.usage', '#00d2ff', '%'), true)

  // 堆内存 (MB)
  const heapChart = echarts.getInstanceByDom(document.getElementById('heap'))
  if (heapChart) {
    const used = timeseries('jvm.memory.heap.used').map(([t, v]) => [t, v / 1048576])
    const max = timeseries('jvm.memory.heap.max').map(([t, v]) => [t, v / 1048576])
    heapChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v} MB` },
      legend: { data: ['已用', '上限'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#00e676', '#8b949e'],
      series: [
        gbSeries(used, '#00e676', '已用'),
        { ...gbSeries(max, '#8b949e', '上限'), lineStyle: { color: '#8b949e', width: 1, type: 'dashed' } }
      ]
    }, true)
  }

  // 非堆内存 (MB)
  const nonheapChart = echarts.getInstanceByDom(document.getElementById('nonheap'))
  if (nonheapChart) {
    const used = timeseries('jvm.memory.nonheap.used').map(([t, v]) => [t, v / 1048576])
    const max = timeseries('jvm.memory.nonheap.max').map(([t, v]) => [t, v / 1048576])
    nonheapChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v} MB` },
      legend: { data: ['已用', '上限'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#ffb74d', '#8b949e'],
      series: [
        gbSeries(used, '#ffb74d', '已用'),
        { ...gbSeries(max, '#8b949e', '上限'), lineStyle: { color: '#8b949e', width: 1, type: 'dashed' } }
      ]
    }, true)
  }

  // GC
  const gcChart = echarts.getInstanceByDom(document.getElementById('gc'))
  if (gcChart) {
    const gcMap = collectGc()
    const gcNames = Object.keys(gcMap)
    const gcSeries = []
    const colorPool = ['#7c4dff', '#00d2ff', '#ffb74d', '#ff5252', '#00e676']
    gcNames.forEach((name, i) => {
      gcSeries.push({
        name,
        type: 'line',
        showSymbol: false,
        smooth: true,
        lineStyle: { width: 2 },
        data: gcMap[name]
      })
    })
    gcChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' } },
      legend: { data: gcNames, top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: colorPool,
      series: gcSeries.length ? gcSeries : [{ type: 'line', data: [] }]
    }, true)
  }

  // 线程
  const threadChart = echarts.getInstanceByDom(document.getElementById('thread'))
  if (threadChart) {
    const live = timeseries('jvm.thread.live').map(([t, v]) => [t, Math.round(v)])
    const daemon = timeseries('jvm.thread.daemon').map(([t, v]) => [t, Math.round(v)])
    const peak = timeseries('jvm.thread.peak').map(([t, v]) => [t, Math.round(v)])
    threadChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' } },
      legend: { data: ['存活', '守护', '峰值'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#448aff', '#ffb74d', '#7c4dff'],
      series: [
        gbSeries(live, '#448aff', '存活'),
        gbSeries(daemon, '#ffb74d', '守护'),
        gbSeries(peak, '#7c4dff', '峰值')
      ]
    }, true)
  }

  // 类加载
  const classChart = echarts.getInstanceByDom(document.getElementById('class'))
  if (classChart) {
    const loaded = timeseries('jvm.class.loaded').map(([t, v]) => [t, Math.round(v)])
    classChart.setOption(seriesOption('jvm.class.loaded', '#ff7ab6', '个'), true)
  }

  // 磁盘
  const diskChart = echarts.getInstanceByDom(document.getElementById('disk'))
  if (diskChart) {
    const data = timeseries('jvm.disk.usage').map(([t, v]) => [t, v])
    diskChart.setOption(seriesOption('jvm.disk.usage', '#ff5252', '%'), true)
  }

  // 内存池 (MB)
  const mempoolChart = echarts.getInstanceByDom(document.getElementById('mempool'))
  if (mempoolChart) {
    const poolMap = collectPools()
    const poolNames = Object.keys(poolMap)
    const series = poolNames.map((name, i) => ({
      name,
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2 },
      data: poolMap[name].map(([t, v]) => [t, v / 1048576])
    }))
    const colorPool = ['#00b368', '#00d2ff', '#ff7ab6', '#ffb74d', '#7c4dff', '#448aff', '#ff5252', '#00e676']
    mempoolChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v} MB` },
      legend: { data: poolNames, top: 4, type: 'scroll', textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: colorPool,
      series: series.length ? series : [{ type: 'line', data: [] }]
    }, true)
  }
}

const initChartsIfNeeded = () => {
  for (const c of CHARTS_CONFIG) {
    const el = document.getElementById(c.id)
    if (el && !echarts.getInstanceByDom(el)) {
      echarts.init(el)
    }
  }
}

// charts computed for template (config driven)
const charts = CHARTS_CONFIG

let autoRefreshTimer = null

onMounted(async () => {
  await fetchServices()
  await loadAll()
  autoRefreshTimer = setInterval(() => {
    loadAll()
  }, 15000)
})

onBeforeUnmount(() => {
  if (autoRefreshTimer) clearInterval(autoRefreshTimer)
  for (const c of CHARTS_CONFIG) {
    const el = document.getElementById(c.id)
    const inst = echarts.getInstanceByDom(el)
    if (inst) inst.dispose()
  }
})
</script>

<style scoped>
.jvm-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
  padding: 16px 20px;
  background: linear-gradient(135deg, rgba(0, 210, 255, 0.08), rgba(124, 77, 255, 0.08));
  border: 1px solid #21262d;
  border-radius: 12px;
}

.jvm-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  background: linear-gradient(90deg, #00d2ff, #7c4dff);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

.jvm-sub {
  display: block;
  color: #8b949e;
  font-size: 13px;
  margin-top: 2px;
}

.query-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}

.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.filter-label {
  color: #8b949e;
}

.stat-card {
  border: 1px solid #21262d;
  border-radius: 12px;
  margin-bottom: 16px;
}

.stat-title {
  color: #8b949e;
  font-size: 13px;
}

.stat-value {
  font-size: 20px;
  font-weight: 700;
  margin-top: 4px;
}

.stat-sub {
  color: #8b949e;
  font-size: 12px;
  margin-top: 2px;
}

.chart-card {
  border: 1px solid #21262d;
  border-radius: 12px;
  margin-bottom: 16px;
}

.chart-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 8px;
}

.chart-title {
  font-weight: 600;
  color: #e6edf3;
}

.chart-sub {
  color: #8b949e;
  font-size: 12px;
}

.chart-box {
  width: 100%;
  height: 260px;
}
</style>