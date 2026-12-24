<template>
  <a-config-provider :theme="themeConfig">
    <a-layout style="min-height: 100vh">
      <a-layout-header class="app-header">
        <div class="header-left">
          <div class="logo-badge">
            <i class="fas fa-chart-line"></i>
          </div>
          <h1 class="app-title">apm-ai Monitor</h1>
        </div>
        <div class="header-right">
          <a-tag color="cyan" class="live-tag">
            <i class="fas fa-circle" style="font-size: 8px; margin-right: 6px"></i>
            Live
          </a-tag>
        </div>
      </a-layout-header>
      <a-layout>
        <a-layout-sider :width="200" class="app-sider">
          <a-menu
            mode="inline"
            :selectedKeys="selectedKeys"
            class="app-menu"
            @click="onMenuClick"
          >
            <a-menu-item key="topology">
              <i class="fas fa-project-diagram menu-icon"></i>
              <span>拓扑图</span>
            </a-menu-item>
            <a-menu-item key="traces">
              <i class="fas fa-link menu-icon"></i>
              <span>链路追踪</span>
            </a-menu-item>
            <a-menu-item key="logs">
              <i class="fas fa-scroll menu-icon"></i>
              <span>日志查询</span>
            </a-menu-item>
            <a-menu-item key="database">
              <i class="fas fa-database menu-icon"></i>
              <span>数据库</span>
            </a-menu-item>
            <a-menu-item key="jvm">
              <i class="fas fa-heartbeat menu-icon"></i>
              <span>JVM 监控</span>
            </a-menu-item>
            <a-menu-item key="diagnose">
              <i class="fas fa-bolt menu-icon"></i>
              <span>Arthas 诊断</span>
            </a-menu-item>
            <a-menu-item key="ai">
              <i class="fas fa-brain menu-icon"></i>
              <span>AI 分析</span>
            </a-menu-item>
            <a-menu-divider style="margin: 4px 0; border-color: #21262d" />
            <a-menu-item key="settings">
              <i class="fas fa-cog menu-icon"></i>
              <span>系统设置</span>
            </a-menu-item>
          </a-menu>
        </a-layout-sider>
        <a-layout-content class="app-content">
          <router-view />
        </a-layout-content>
      </a-layout>
    </a-layout>
  </a-config-provider>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { theme } from 'ant-design-vue'

const route = useRoute()
const router = useRouter()

const themeConfig = {
  algorithm: theme.darkAlgorithm,
  token: {
    colorPrimary: '#00d2ff',
    colorSuccess: '#00e676',
    colorWarning: '#ffb74d',
    colorError: '#ff5252',
    colorInfo: '#448aff',
    colorBgBase: '#0d1117',
    colorBgContainer: '#161b22',
    colorBgElevated: '#1c2333',
    colorBgLayout: '#0d1117',
    colorBorder: '#30363d',
    colorBorderSecondary: '#21262d',
    colorText: '#e6edf3',
    colorTextSecondary: '#8b949e',
    borderRadius: 8,
    fontSize: 14
  },
  components: {
    Card: {
      colorBgContainer: '#161b22',
      headerBg: '#1c2333'
    },
    Table: {
      colorBgContainer: '#161b22',
      headerBg: '#1c2333',
      headerSplitColor: '#21262d'
    },
    Menu: {
      darkItemBg: '#0d1117',
      darkItemSelectedBg: '#00d2ff22',
      darkItemSelectedColor: '#00d2ff',
      darkItemHoverBg: '#21262d'
    },
    Layout: {
      headerBg: '#161b22',
      siderBg: '#0d1117',
      bodyBg: '#0d1117'
    }
  }
}

const selectedKeys = computed(() => {
  if (route.name === 'LogQuery') return ['logs']
  if (route.name === 'Topology') return ['topology']
  if (route.name === 'Database') return ['database']
  if (route.name === 'JvmMetrics') return ['jvm']
  if (route.name === 'Diagnose') return ['diagnose']
  if (route.name === 'AiAnalysis') return ['ai']
  if (route.name === 'SystemSettings') return ['settings']
  return ['traces']
})

const onMenuClick = ({ key }) => {
  if (key === 'logs') {
    router.push('/logs')
  } else if (key === 'topology') {
    router.push('/topology')
  } else if (key === 'database') {
    router.push('/database')
  } else if (key === 'jvm') {
    router.push('/jvm')
  } else if (key === 'diagnose') {
    router.push('/diagnose')
  } else if (key === 'ai') {
    router.push('/ai')
  } else if (key === 'settings') {
    router.push('/settings')
  } else {
    router.push('/')
  }
}
</script>

<style scoped>
.app-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 56px;
  padding: 0 24px;
  border-bottom: 1px solid #21262d;
  background: linear-gradient(90deg, #161b22 0%, #1c2333 100%);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.4);
}

.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.logo-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: linear-gradient(135deg, #00d2ff 0%, #3a7bd5 100%);
  color: #0d1117;
  font-size: 16px;
  box-shadow: 0 0 12px rgba(0, 210, 255, 0.4);
}

.app-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  background: linear-gradient(90deg, #00d2ff, #7c4dff);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  letter-spacing: 0.5px;
}

.live-tag {
  border: none;
  background: rgba(0, 230, 118, 0.15);
}

.app-sider {
  border-right: 1px solid #21262d;
}

.app-menu {
  height: 100%;
  border-right: 0;
  padding-top: 8px;
}

.menu-icon {
  margin-right: 10px;
  width: 16px;
  color: #8b949e;
}

.app-content {
  padding: 24px;
  overflow: auto;
}
</style>
