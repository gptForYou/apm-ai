<template>
  <div>
    <a-page-header title="服务拓扑" sub-title="实时服务调用关系图" />

    <a-card>
      <div style="margin-bottom: 16px; display: flex; align-items: center; gap: 16px;">
        <span>时间范围：</span>
        <a-select v-model:value="timeRange" style="width: 160px" @change="fetchTopology">
          <a-select-option :value="300000">最近 5 分钟</a-select-option>
          <a-select-option :value="900000">最近 15 分钟</a-select-option>
          <a-select-option :value="3600000">最近 1 小时</a-select-option>
          <a-select-option :value="86400000">最近 24 小时</a-select-option>
        </a-select>
        <a-button @click="fetchTopology">刷新</a-button>
        <span style="color: #888; font-size: 12px;" v-if="lastUpdated">
          更新于 {{ lastUpdated }}
        </span>
      </div>

      <div v-if="loading" style="text-align: center; padding: 60px">
        <a-spin size="large" />
      </div>
      <div v-else-if="noData" style="text-align: center; padding: 60px; color: #888">
        暂无拓扑数据，请确认有服务调用数据
      </div>
      <div ref="chartRef" style="width: 100%; height: 600px"></div>
    </a-card>

    <a-card v-if="topology && topology.nodes && topology.nodes.length" style="margin-top: 16px">
      <h3>节点列表</h3>
      <a-table
        :columns="nodeColumns"
        :data-source="nodeData"
        :pagination="{ pageSize: 10 }"
        size="small"
        row-key="id"
      >
        <template #real="{ text }">
          <a-tag :color="text ? 'green' : 'orange'">{{ text ? '真实服务' : '虚拟节点' }}</a-tag>
        </template>
        <template #latency="{ text }">
          <span :style="{ color: text > 100 ? '#ff4d4f' : text > 50 ? '#faad14' : '#52c41a' }">
            {{ formatLatency(text) }}
          </span>
        </template>
        <template #errorRate="{ text }">
          <span :style="{ color: text > 0.1 ? '#ff4d4f' : 'inherit' }">
            {{ (text * 100).toFixed(1) }}%
          </span>
        </template>
      </a-table>
    </a-card>

    <a-card v-if="topology && topology.edges && topology.edges.length" style="margin-top: 16px">
      <h3>调用关系列表</h3>
      <a-table
        :columns="edgeColumns"
        :data-source="edgeData"
        :pagination="{ pageSize: 10 }"
        size="small"
        row-key="id"
      >
        <template #latency="{ text }">
          <span :style="{ color: text > 100 ? '#ff4d4f' : text > 50 ? '#faad14' : '#52c41a' }">
            {{ formatLatency(text) }}
          </span>
        </template>
        <template #errorRate="{ text }">
          <span :style="{ color: text > 0.1 ? '#ff4d4f' : 'inherit' }">
            {{ (text * 100).toFixed(1) }}%
          </span>
        </template>
      </a-table>
    </a-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import * as echarts from 'echarts'
import axios from 'axios'

const chartRef = ref(null)
const timeRange = ref(3600000)
const topology = ref(null)
const loading = ref(false)
const lastUpdated = ref('')
let chart = null
let resizeHandler = null

const edgeColumns = [
  { title: '源服务', dataIndex: 'source', key: 'source' },
  { title: '目标服务', dataIndex: 'target', key: 'target' },
  { title: '调用次数', dataIndex: 'cpm', key: 'cpm' },
  { title: '平均延迟', dataIndex: 'latency', key: 'latency', slots: { customRender: 'latency' } },
  { title: '错误率', dataIndex: 'errorRate', key: 'errorRate', slots: { customRender: 'errorRate' } }
]

const nodeColumns = [
  { title: '名称', dataIndex: 'name', key: 'name' },
  { title: '类型', dataIndex: 'type', key: 'type' },
  { title: '节点属性', dataIndex: 'real', key: 'real', slots: { customRender: 'real' } },
  { title: '调用次数', dataIndex: 'cpm', key: 'cpm' },
  { title: '平均延迟', dataIndex: 'avgLatency', key: 'avgLatency', slots: { customRender: 'latency' } },
  { title: '错误率', dataIndex: 'errorRate', key: 'errorRate', slots: { customRender: 'errorRate' } }
]

const nodeData = computed(() => {
  if (!topology.value || !topology.value.nodes) return []
  return topology.value.nodes.map(n => ({
    id: n.id,
    name: n.name,
    type: n.type,
    real: n.real,
    cpm: n.cpm,
    avgLatency: n.avgLatency || 0,
    errorRate: n.errorRate || 0
  }))
})

const edgeData = computed(() => {
  if (!topology.value || !topology.value.edges) return []
  return topology.value.edges.map((e, i) => ({
    id: `${e.source}->${e.target}-${i}`,
    source: e.source,
    target: e.target,
    cpm: e.cpm,
    latency: e.avgLatency,
    errorRate: e.errorRate
  }))
})

const noData = computed(() => {
  return !loading.value && (!topology.value || !topology.value.nodes || topology.value.nodes.length === 0)
})

const fetchTopology = async () => {
  loading.value = true
  try {
    const res = await axios.get('/api/topology', { params: { duration: timeRange.value } })
    topology.value = res.data
    lastUpdated.value = new Date().toLocaleTimeString()
    renderChart()
  } catch (e) {
    console.error('Failed to fetch topology:', e)
  } finally {
    loading.value = false
  }
}

const renderChart = () => {
  if (!chart || !topology.value) return

  const nodes = topology.value.nodes.map(n => {
    const cpm = n.cpm || 1
    return {
      id: n.id,
      name: n.name,
      symbolSize: Math.max(20, Math.min(60, Math.sqrt(cpm) * 4)),
      category: n.real ? 0 : 1,
      itemStyle: {
        color: n.real ? '#52c41a' : getNodeColor(n.type),
        borderColor: n.real ? '#389e0d' : '#d48806',
        borderWidth: 2
      },
      label: {
        show: true,
        position: 'right',
        fontSize: 11
      },
      value: cpm
    }
  })

  const links = topology.value.edges.map(e => ({
    source: e.source,
    target: e.target,
    value: e.cpm,
    lineStyle: {
      width: Math.max(1, Math.min(6, Math.log2(e.cpm + 1))),
      color: e.errorRate > 0.1 ? '#ff4d4f' : '#1890ff',
      curveness: 0.2
    },
    label: {
      show: true,
      formatter: e.cpm > 10 ? `${e.cpm}` : '',
      fontSize: 10
    }
  }))

  chart.setOption({
    tooltip: {
      trigger: 'item',
      formatter: (params) => {
        if (params.dataType === 'node') {
          const node = topology.value.nodes.find(n => n.id === params.data.id)
          if (!node) return ''
          return `<b>${node.name}</b><br/>` +
            `类型: ${node.type}<br/>` +
            `${node.real ? '真实服务' : '虚拟节点'}<br/>` +
            `调用: ${node.cpm || 0} 次<br/>` +
            `平均延迟: ${formatLatency(node.avgLatency || 0)}<br/>` +
            `错误率: ${((node.errorRate || 0) * 100).toFixed(1)}%`
        }
        if (params.dataType === 'edge') {
          const edge = topology.value.edges.find(e => e.source === params.data.source && e.target === params.data.target)
          if (!edge) return ''
          return `${edge.source} → ${edge.target}<br/>调用: ${edge.cpm} 次<br/>延迟: ${formatLatency(edge.avgLatency)}<br/>错误率: ${(edge.errorRate * 100).toFixed(1)}%`
        }
        return ''
      }
    },
    legend: {
      data: ['真实服务', '虚拟节点'],
      top: 10
    },
    animationDuration: 500,
    animationEasingUpdate: 'quinticInOut',
    series: [{
      type: 'graph',
      layout: 'force',
      roam: true,
      draggable: true,
      label: { show: true, position: 'right' },
      edgeLabel: { show: true },
      force: {
        repulsion: 300,
        edgeLength: [80, 200],
        gravity: 0.1
      },
      categories: [
        { name: '真实服务', itemStyle: { color: '#52c41a' } },
        { name: '虚拟节点', itemStyle: { color: '#faad14' } }
      ],
      data: nodes,
      links: links,
      emphasis: {
        focus: 'adjacency',
        lineStyle: { width: 4 }
      }
    }]
  }, true)
}

const getNodeColor = (type) => {
  const colorMap = {
    DATABASE: '#1890ff',
    MYSQL: '#1890ff',
    MARIADB: '#1890ff',
    POSTGRESQL: '#1890ff',
    POSTGRES: '#1890ff',
    ORACLE: '#1890ff',
    SQLSERVER: '#1890ff',
    SQLITE: '#1890ff',
    H2: '#1890ff',
    HTTP: '#52c41a',
    RPC: '#722ed1',
    MQ: '#fa8c16',
    CACHE: '#eb2f96',
    REDIS: '#d4380d',
    UNKNOWN: '#bfbfbf'
  }
  return colorMap[type] || '#faad14'
}

const formatLatency = (ms) => {
  if (ms < 1) return '<1ms'
  if (ms < 1000) return `${ms.toFixed(1)}ms`
  return `${(ms / 1000).toFixed(2)}s`
}

onMounted(() => {
  chart = echarts.init(chartRef.value)
  fetchTopology()
  resizeHandler = () => chart && chart.resize()
  window.addEventListener('resize', resizeHandler)
})

onBeforeUnmount(() => {
  if (resizeHandler) window.removeEventListener('resize', resizeHandler)
  if (chart) chart.dispose()
})
</script>
