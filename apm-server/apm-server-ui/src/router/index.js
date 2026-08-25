import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  {
    path: '/',
    name: 'TraceList',
    component: () => import('../views/TraceList.vue')
  },
  {
    path: '/topology',
    name: 'Topology',
    component: () => import('../views/Topology.vue')
  },
  {
    path: '/logs',
    name: 'LogQuery',
    component: () => import('../views/LogQuery.vue')
  },
  {
    path: '/database',
    name: 'Database',
    component: () => import('../views/Database.vue')
  },
  {
    path: '/jvm',
    name: 'JvmMetrics',
    component: () => import('../views/JvmMetrics.vue')
  },
  {
    path: '/diagnose',
    name: 'Diagnose',
    component: () => import('../views/Diagnose.vue')
  },
  {
    path: '/ai',
    name: 'AiAnalysis',
    component: () => import('../views/AiAnalysis.vue')
  },
  {
    path: '/settings',
    name: 'SystemSettings',
    component: () => import('../views/SystemSettings.vue')
  },
  {
    path: '/trace/:traceId',
    name: 'TraceDetail',
    component: () => import('../views/TraceDetail.vue')
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

export default router
