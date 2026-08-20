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
  { id: 'mempool', title: '内存池 (Memory Pool)', sub: 'MB', color: '#00b368' },
  { id: 'gc', title: 'GC 次数', sub: '累计次数', color: '#7c4dff' },
  { id: 'gcTime', title: 'GC 耗时', sub: 'ms', color: '#ffb74d' },
  { id: 'thread', title: '线程数', sub: '个', color: '#448aff' },
  { id: 'threadState', title: '线程状态分布', sub: '个', color: '#00d2ff' },
  { id: 'class', title: '类加载', sub: '个', color: '#ff7ab6' },
  { id: 'jit', title: 'JIT 编译耗时', sub: 'ms', color: '#7c4dff' },
  { id: 'osmem', title: '物理内存', sub: 'GB', color: '#00e676' },
  { id: 'disk', title: '磁盘使用率', sub: '%', color: '#ff5252' },
  { id: 'diskio', title: '磁盘读写吞吐', sub: 'MB/s', color: '#00b368' },
  { id: 'network', title: '网络收发吞吐', sub: 'KB/s', color: '#00d2ff' }
]

// 页面需要的全部指标名（按图表分组）。DiskIO/Network 仅 Linux 上报，缺数据时图表留空不报错。
const REQUIRED_NAMES = [
  { chart: 'cpu', names: ['jvm.cpu.usage'] },
  { chart: 'heap', names: ['jvm.memory.heap.used', 'jvm.memory.heap.max'] },
  { chart: 'nonheap', names: ['jvm.memory.nonheap.used', 'jvm.memory.nonheap.max'] },
  { chart: 'mempool', names: ['jvm.memory.pool.used'] },
  { chart: 'gc', names: ['jvm.gc.count'] },
  { chart: 'gcTime', names: ['jvm.gc.time'] },
  { chart: 'thread', names: ['jvm.thread.live', 'jvm.thread.daemon', 'jvm.thread.peak'] },
  { chart: 'threadState', names: ['jvm.thread.state'] },
  { chart: 'class', names: ['jvm.class.loaded'] },
  { chart: 'jit', names: ['jvm.jit.compile_time'] },
  { chart: 'osmem', names: ['jvm.os.total_physical_memory', 'jvm.os.free_physical_memory', 'jvm.os.total_swap', 'jvm.os.free_swap'] },
  { chart: 'disk', names: ['jvm.disk.usage'] },
  { chart: 'diskio', names: ['jvm.disk.read_throughput', 'jvm.disk.write_throughput'] },
  { chart: 'network', names: ['jvm.network.receive_throughput', 'jvm.network.send_throughput'] }
]

// 每序列最多保留的采样点（抽稀），控制前端渲染量；始终保留最后一个点（最新值）
const MAX_POINTS = 300
const downsample = (points) => {
  if (points.length <= MAX_POINTS) return points
  const step = Math.ceil(points.length / (MAX_POINTS - 1))
  const out = points.filter((_, i) => i % step === 0)
  if (out[out.length - 1] !== points[points.length - 1]) out.push(points[points.length - 1])
  return out
}

const statCards = ref([])

const fmtGB = (v) => (v / 1024 / 1024 / 1024).toFixed(2)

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

const loadAll = async () => {
  try {
    const end = Date.now()
    const start = end - timeRange.value
    const params = { start, end, limit: 5000 }
    if (serviceName.value) params.service = serviceName.value

    // 按指标名并行查询：避免单次全量查询被 limit 截断，保证每序列时间范围完整
    const nameList = [...new Set(REQUIRED_NAMES.flatMap(group => group.names))]
    const responses = await Promise.all(
      nameList.map(name => axios.get('/api/metrics', { params: { ...params, name } }))
    )
    allMetrics.value = responses.flatMap(res => res.data.metrics || [])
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

  // 磁盘取使用率最高的盘（所有盘都>0时算系统盘更有意义，这里取最大使用率的盘）
  let diskUsage = null
  let diskName = ''
  const diskMap = collectTagSeries('jvm.disk.usage', 'disk_name')
  for (const [name, points] of Object.entries(diskMap)) {
    const last = points[points.length - 1]
    if (last && (!diskUsage || last[1] > diskUsage.value)) {
      diskUsage = { value: last[1] }
      diskName = name
    }
  }

  statCards.value = [
    { title: 'CPU', display: cpu && cpu.value >= 0 ? cpu.value.toFixed(2) + '%' : 'N/A', sub: '进程使用率', color: '#00d2ff' },
    { title: '堆内存使用', display: heapUsed ? fmtGB(heapUsed.value) + ' G' : 'N/A', sub: heapMax ? '上限 ' + fmtGB(heapMax.value) + ' G' : '', color: '#00e676' },
    { title: '非堆内存', display: nonheapUsed ? fmtGB(nonheapUsed.value) + ' G' : 'N/A', sub: '已使用', color: '#ffb74d' },
    { title: '线程', display: threadLive ? Math.round(threadLive.value) : 'N/A', sub: threadDaemon ? '守护 ' + Math.round(threadDaemon.value) : '', color: '#448aff' },
    { title: '已加载类', display: classLoaded ? Math.round(classLoaded.value) : 'N/A', sub: 'class', color: '#ff7ab6' },
    { title: '磁盘使用', display: diskUsage && diskUsage.value >= 0 ? diskUsage.value.toFixed(2) + '%' : 'N/A', sub: diskName ? diskName + ' 最高' : '使用率', color: '#ff5252' }
  ]
}

const timeseries = (name, tagKey, tagValue) => {
  let items = allMetrics.value.filter(m => m.name === name)
  if (tagKey) {
    items = items.filter(m => m.tags && m.tags[tagKey] === tagValue)
  }
  items.sort((a, b) => a.timestamp - b.timestamp)
  return downsample(items.map(m => [m.timestamp, m.value]))
}

const collectTagSeries = (name, tagKey) => {
  const map = {}
  for (const m of allMetrics.value) {
    if (m.name === name && m.tags && m.tags[tagKey]) {
      if (!map[m.tags[tagKey]]) map[m.tags[tagKey]] = []
      map[m.tags[tagKey]].push([m.timestamp, m.value])
    }
  }
  for (const key of Object.keys(map)) {
    map[key].sort((a, b) => a[0] - b[0])
    map[key] = downsample(map[key])
  }
  return map
}

const seriesOption = (name, color, unit, tagKey, tagValue) => {
  const data = timeseries(name, tagKey, tagValue)
  return {
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#1c2333',
      borderColor: '#30363d',
      textStyle: { color: '#e6edf3' },
      valueFormatter: (v) => (unit === '%' ? v.toFixed(2) : v) + ' ' + unit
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
  for (const key of Object.keys(poolMap)) {
    poolMap[key].sort((a, b) => a[0] - b[0])
    poolMap[key] = downsample(poolMap[key])
  }
  return poolMap
}

// 按时间戳聚合所有 tag 序列（用于磁盘/网络吞吐全盘求和）
const sumByTime = (name) => {
  const map = new Map()
  for (const m of allMetrics.value) {
    if (m.name !== name) continue
    const cur = map.get(m.timestamp)
    if (cur == null) {
      map.set(m.timestamp, m.value)
    } else {
      map.set(m.timestamp, cur + m.value)
    }
  }
  const points = [...map.entries()].sort((a, b) => a[0] - b[0])
  return downsample(points)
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
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} MB` },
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
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} MB` },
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

  // GC 次数
  const gcChart = echarts.getInstanceByDom(document.getElementById('gc'))
  if (gcChart) {
    const gcMap = collectTagSeries('jvm.gc.count', 'gc_name')
    const gcNames = Object.keys(gcMap)
    const colorPool = ['#7c4dff', '#00d2ff', '#ffb74d', '#ff5252', '#00e676']
    const gcSeries = gcNames.map((name, i) => ({
      name,
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2 },
      data: gcMap[name]
    }))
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

  // GC 耗时
  const gcTimeChart = echarts.getInstanceByDom(document.getElementById('gcTime'))
  if (gcTimeChart) {
    const gcMap = collectTagSeries('jvm.gc.time', 'gc_name')
    const gcNames = Object.keys(gcMap)
    const colorPool = ['#ffb74d', '#ff5252', '#00e676', '#7c4dff', '#00d2ff']
    const gcSeries = gcNames.map((name, i) => ({
      name,
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2 },
      data: gcMap[name]
    }))
    gcTimeChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v} ms` },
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

  // 磁盘使用率（按盘拆线）
  const diskChart = echarts.getInstanceByDom(document.getElementById('disk'))
  if (diskChart) {
    const diskMap = collectTagSeries('jvm.disk.usage', 'disk_name')
    const diskNames = Object.keys(diskMap)
    const diskSeries = diskNames.map((name, i) => ({
      name,
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2 },
      data: diskMap[name]
    }))
    const colorPool = ['#ff5252', '#00b368', '#7c4dff', '#448aff', '#ffb74d', '#00d2ff']
    diskChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} %` },
      legend: { data: diskNames, top: 4, type: 'scroll', textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: colorPool,
      series: diskSeries.length ? diskSeries : [{ type: 'line', data: [] }]
    }, true)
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
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} MB` },
      legend: { data: poolNames, top: 4, type: 'scroll', textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: colorPool,
      series: series.length ? series : [{ type: 'line', data: [] }]
    }, true)
  }

  // 线程状态分布 (堆叠面积)
  const threadStateChart = echarts.getInstanceByDom(document.getElementById('threadState'))
  if (threadStateChart) {
    const stateMap = collectTagSeries('jvm.thread.state', 'state')
    const stateNames = Object.keys(stateMap)
    const stateColors = {
      NEW: '#8b949e',
      RUNNABLE: '#00e676',
      BLOCKED: '#ff5252',
      WAITING: '#ffb74d',
      TIMED_WAITING: '#00d2ff',
      TERMINATED: '#7c4dff'
    }
    const stateSeries = stateNames.map(name => ({
      name,
      type: 'line',
      stack: 'total',
      showSymbol: false,
      smooth: true,
      areaStyle: { opacity: 0.35 },
      data: stateMap[name]
    }))
    threadStateChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' } },
      legend: { data: stateNames, top: 4, type: 'scroll', textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: stateNames.map(n => stateColors[n] || '#8b949e'),
      series: stateSeries.length ? stateSeries : [{ type: 'line', stack: 'total', data: [] }]
    }, true)
  }

  // JIT 编译耗时
  const jitChart = echarts.getInstanceByDom(document.getElementById('jit'))
  if (jitChart) {
    const data = timeseries('jvm.jit.compile_time').map(([t, v]) => [t, v])
    jitChart.setOption(seriesOption('jvm.jit.compile_time', '#7c4dff', 'ms'), true)
  }

  // 物理内存 / 交换 (字节统一转 GB)
  const osmemChart = echarts.getInstanceByDom(document.getElementById('osmem'))
  if (osmemChart) {
    const toGb = (points) => points.map(([t, v]) => [t, v / 1073741824])
    // 时间戳对齐：相同时刻才做差，缺某序列时估值返回原序列
    const alignSubtract = (minuend, subtrahendMap) => {
      const n = minuend.length
      const out = new Array(n)
      for (let i = 0; i < n; i++) {
        const [t, tv] = minuend[i]
        const sv = subtrahendMap.get(t)
        out[i] = [t, sv == null ? tv : tv - sv]
      }
      return out
    }
    const totalMem = timeseries('jvm.os.total_physical_memory')
    const freeMem = timeseries('jvm.os.free_physical_memory')
    const physUsed = toGb(alignSubtract(totalMem, new Map(freeMem)))
    const totalSwap = timeseries('jvm.os.total_swap')
    const freeSwap = timeseries('jvm.os.free_swap')
    const swapUsed = toGb(alignSubtract(totalSwap, new Map(freeSwap)))
    const physTotalGb = toGb(totalMem)
    const swapTotalGb = toGb(totalSwap)
    osmemChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} GB` },
      legend: { data: ['物理内存总量', '物理内存已用', '交换总量', '交换已用'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e' }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#8b949e', '#00e676', '#a076ff', '#ffb74d'],
      series: [
        { ...gbSeries(physTotalGb, '#8b949e', '物理内存总量'), lineStyle: { color: '#8b949e', width: 1, type: 'dashed' } },
        gbSeries(physUsed, '#00e676', '物理内存已用'),
        { ...gbSeries(swapTotalGb, '#a076ff', '交换总量'), lineStyle: { color: '#a076ff', width: 1, type: 'dashed' } },
        gbSeries(swapUsed, '#ffb74d', '交换已用')
      ]
    }, true)
  }

  // 磁盘 IO 吞吐 (MB/s, 全盘聚合)
  const diskioChart = echarts.getInstanceByDom(document.getElementById('diskio'))
  if (diskioChart) {
    const read = sumByTime('jvm.disk.read_throughput').map(([t, v]) => [t, v / 1048576])
    const write = sumByTime('jvm.disk.write_throughput').map(([t, v]) => [t, v / 1048576])
    diskioChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} MB/s` },
      legend: { data: ['读', '写'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e', formatter: (v) => v.toFixed(2) }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#00b368', '#ff5252'],
      series: [gbSeries(read, '#00b368', '读'), gbSeries(write, '#ff5252', '写')]
    }, true)
  }

  // 网络吞吐 (KB/s, 全网卡聚合)
  const networkChart = echarts.getInstanceByDom(document.getElementById('network'))
  if (networkChart) {
    const recv = sumByTime('jvm.network.receive_throughput').map(([t, v]) => [t, v / 1024])
    const send = sumByTime('jvm.network.send_throughput').map(([t, v]) => [t, v / 1024])
    networkChart.setOption({
      tooltip: { trigger: 'axis', backgroundColor: '#1c2333', borderColor: '#30363d', textStyle: { color: '#e6edf3' }, valueFormatter: (v) => `${v.toFixed(2)} KB/s` },
      legend: { data: ['接收', '发送'], top: 4, textStyle: { color: '#e6edf3' } },
      grid: { left: 60, right: 20, top: 30, bottom: 30 },
      xAxis: { type: 'time', axisLine: { lineStyle: { color: '#30363d' } }, axisLabel: { color: '#8b949e' } },
      yAxis: { type: 'value', axisLabel: { color: '#8b949e', formatter: (v) => v.toFixed(2) }, splitLine: { lineStyle: { color: '#21262d' } } },
      color: ['#00d2ff', '#ff7ab6'],
      series: [gbSeries(recv, '#00d2ff', '接收'), gbSeries(send, '#ff7ab6', '发送')]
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