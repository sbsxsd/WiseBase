<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const showHeader = computed(() => route.path !== '/login')
const activeMenu = computed(() => {
  if (route.path.startsWith('/kbs')) return '/kbs'
  if (route.path.startsWith('/chat')) return '/chat'
  if (route.path.startsWith('/debug')) return '/debug'
  if (route.path.startsWith('/learn')) return '/learn'
  return route.path
})

function onMenuSelect(path: string) {
  router.push(path)
}

function logout() {
  auth.logout()
  router.push('/login')
}
</script>

<template>
  <el-container class="app-shell">
    <el-header v-if="showHeader" class="app-header" height="56px">
      <div class="brand" @click="router.push('/kbs')">WiseBase</div>
      <el-menu mode="horizontal" :default-active="activeMenu" class="nav-menu" :ellipsis="false" @select="onMenuSelect">
        <el-menu-item index="/kbs">知识库</el-menu-item>
        <el-menu-item index="/learn">生成讲解</el-menu-item>
        <el-menu-item index="/chat">智能问答</el-menu-item>
        <el-menu-item index="/debug">检索调试</el-menu-item>
      </el-menu>
      <div class="user-area">
        <span class="username">{{ auth.user?.nickname || auth.user?.username }}</span>
        <el-button link type="danger" @click="logout">退出</el-button>
      </div>
    </el-header>
    <el-main class="app-main">
      <router-view />
    </el-main>
  </el-container>
</template>

<style scoped>
.app-shell {
  min-height: 100vh;
}
.app-header {
  display: flex;
  align-items: center;
  gap: 24px;
  border-bottom: 1px solid var(--el-border-color-light);
  background: #fff;
}
.brand {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 1px;
  color: var(--el-color-primary);
  cursor: pointer;
  white-space: nowrap;
}
.nav-menu {
  flex: 1;
  border-bottom: none;
}
.user-area {
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}
.username {
  color: var(--el-text-color-secondary);
  font-size: 14px;
}
.app-main {
  background: #f5f7fa;
  padding: 0;
}
</style>
