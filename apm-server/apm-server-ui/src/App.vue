<template>
  <a-layout style="min-height: 100vh">
    <a-layout-header style="display: flex; align-items: center">
      <h1 style="color: #fff; margin: 0; font-size: 18px">APM Monitor</h1>
    </a-layout-header>
    <a-layout style="flex: 1">
      <a-layout-sider :width="200" style="background: #fff; border-right: 1px solid #f0f0f0">
        <a-menu
          mode="inline"
          :selectedKeys="selectedKeys"
          style="height: 100%; border-right: 0"
          @click="onMenuClick"
        >
          <a-menu-item key="topology">
            <span>拓扑图</span>
          </a-menu-item>
          <a-menu-item key="traces">
            <span>链路追踪</span>
          </a-menu-item>
          <a-menu-item key="logs">
            <span>日志查询</span>
          </a-menu-item>
        </a-menu>
      </a-layout-sider>
      <a-layout-content style="padding: 24px; overflow: auto">
        <router-view />
      </a-layout-content>
    </a-layout>
  </a-layout>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()

const selectedKeys = computed(() => {
  if (route.name === 'LogQuery') return ['logs']
  if (route.name === 'Topology') return ['topology']
  return ['traces']
})

const onMenuClick = ({ key }) => {
  if (key === 'logs') {
    router.push('/logs')
  } else if (key === 'topology') {
    router.push('/topology')
  } else {
    router.push('/')
  }
}
</script>