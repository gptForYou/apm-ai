<template>
  <div>
    <div class="topo-head">
      <div class="topo-head-left">
        <div>
          <h2 class="topo-title">服务拓扑</h2>
          <span class="topo-sub">实时服务调用关系图</span>
        </div>
      </div>
      <div class="topo-head-right">
        <a-tag color="cyan">节点 <b style="margin:0 2px">{{ topology?.nodes?.length || 0 }}</b></a-tag>
        <a-tag color="purple">关系 <b style="margin:0 2px">{{ topology?.edges?.length || 0 }}</b></a-tag>
      </div>
    </div>

    <a-card :bordered="false">
      <div style="margin-bottom: 16px; display: flex; align-items: center; gap: 16px;">
        <span>时间范围：</span>
        <a-select v-model:value="timeRange" style="width: 160px" @change="fetchTopology">
          <a-select-option :value="300000">最近 5 分钟</a-select-option>
          <a-select-option :value="900000">最近 15 分钟</a-select-option>
          <a-select-option :value="3600000">最近 1 小时</a-select-option>
          <a-select-option :value="86400000">最近 24 小时</a-select-option>
        </a-select>
        <a-button type="primary" ghost @click="fetchTopology">
          <i class="fas fa-sync-alt" style="margin-right: 6px"></i>刷新
        </a-button>
        <span style="color: #8b949e; font-size: 12px;" v-if="lastUpdated">
          更新于 {{ lastUpdated }}
        </span>
      </div>

      <div v-if="loading" style="text-align: center; padding: 60px">
        <a-spin size="large" />
      </div>
      <div v-else-if="noData" style="text-align: center; padding: 60px; color: #8b949e">
        暂无拓扑数据，请确认有服务调用数据
      </div>
      <div ref="chartRef" style="width: 100%; height: 600px"></div>
    </a-card>

    <a-card v-if="topology && topology.nodes && topology.nodes.length" :bordered="false" style="margin-top: 16px">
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
          <span :style="{ color: text > 100 ? '#ff5252' : text > 50 ? '#ffb74d' : '#00e676' }">
            {{ formatLatency(text) }}
          </span>
        </template>
        <template #errorRate="{ text }">
          <span :style="{ color: text > 0.1 ? '#ff5252' : 'inherit' }">
            {{ (text * 100).toFixed(1) }}%
          </span>
        </template>
      </a-table>
    </a-card>

    <a-card v-if="topology && topology.edges && topology.edges.length" :bordered="false" style="margin-top: 16px">
      <h3>调用关系列表</h3>
      <a-table
        :columns="edgeColumns"
        :data-source="edgeData"
        :pagination="{ pageSize: 10 }"
        size="small"
        row-key="id"
      >
        <template #latency="{ text }">
          <span :style="{ color: text > 100 ? '#ff5252' : text > 50 ? '#ffb74d' : '#00e676' }">
            {{ formatLatency(text) }}
          </span>
        </template>
        <template #errorRate="{ text }">
          <span :style="{ color: text > 0.1 ? '#ff5252' : 'inherit' }">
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
        color: n.real ? '#00b368' : getNodeColor(n.type),
        borderColor: n.real ? '#00e676' : 'rgba(0,210,255,0.6)',
        borderWidth: 2,
        shadowBlur: 12,
        shadowColor: n.real ? 'rgba(0,230,118,0.35)' : 'rgba(0,210,255,0.35)'
      },
      label: {
        show: true,
        position: 'right',
        fontSize: 11,
        color: '#e6edf3'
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
      color: e.errorRate > 0.1 ? '#ff5252' : 'rgba(0,210,255,0.55)',
      curveness: 0.2,
      opacity: 0.7
    },
    label: {
      show: true,
      formatter: e.cpm > 10 ? `${e.cpm}` : '',
      fontSize: 10,
      color: '#8b949e'
    }
  }))

  chart.setOption({
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'item',
      backgroundColor: '#1c2333',
      borderColor: '#30363d',
      textStyle: { color: '#e6edf3' },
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
      top: 10,
      textStyle: { color: '#e6edf3' }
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
        { name: '真实服务', itemStyle: { color: '#00b368' } },
        { name: '虚拟节点', itemStyle: { color: '#00d2ff' } }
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
    DATABASE: '#00d2ff',
    MYSQL: '#00d2ff',
    MARIADB: '#00d2ff',
    POSTGRESQL: '#00d2ff',
    POSTGRES: '#00d2ff',
    ORACLE: '#00d2ff',
    SQLSERVER: '#00d2ff',
    SQLITE: '#00d2ff',
    H2: '#00d2ff',
    HTTP: '#00e676',
    RPC: '#7c4dff',
    MQ: '#ffb74d',
    CACHE: '#ff7ab6',
    REDIS: '#ff5252',
    UNKNOWN: '#8b949e'
  }
  return colorMap[type] || '#7c4dff'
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

<style scoped>
.topo-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
  padding: 16px 20px;
  background: linear-gradient(135deg, rgba(0, 210, 255, 0.08), rgba(124, 77, 255, 0.08));
  border: 1px solid #21262d;
  border-radius: 12px;
}

.topo-head-left {
  display: flex;
  align-items: center;
  gap: 14px;
}

.topo-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  background: linear-gradient(90deg, #00d2ff, #7c4dff);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

.topo-sub {
  display: block;
  color: #8b949e;
  font-size: 13px;
  margin-top: 2px;
}
</style>
