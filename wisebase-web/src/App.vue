<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const showHeader = computed(() => route.path !== '/login')
const isAdmin = computed(() => auth.user?.role === 'ADMIN')
const activeMenu = computed(() => {
  if (route.path.startsWith('/kbs')) return '/kbs'
  if (route.path.startsWith('/chat')) return '/chat'
  if (route.path.startsWith('/digest')) return '/digest'
  if (route.path.startsWith('/debug')) return '/debug'
  if (route.path.startsWith('/learn')) return '/learn'
  if (route.path.startsWith('/admin')) return '/admin'
  return route.path
})

const userInitial = computed(() => {
  const name = auth.user?.nickname || auth.user?.username || ''
  return name ? name.slice(0, 1).toUpperCase() : 'U'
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
    <el-header v-if="showHeader" class="app-header" :height="'var(--app-header-h)'">
      <div class="brand" @click="router.push('/kbs')">
        <span class="brand-mark">W</span>
        <span class="brand-text">
          <span class="brand-name">WiseBase</span>
          <span class="brand-desc">AI 知识库</span>
        </span>
      </div>
      <el-menu mode="horizontal" :default-active="activeMenu" class="nav-menu" :ellipsis="false" @select="onMenuSelect">
        <el-menu-item index="/kbs">知识库</el-menu-item>
        <el-menu-item index="/learn">学习中心</el-menu-item>
        <el-menu-item index="/chat">智能问答</el-menu-item>
        <el-menu-item index="/digest">每日简报</el-menu-item>
        <el-menu-item index="/debug">检索调试</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin">管理后台</el-menu-item>
      </el-menu>
      <div class="user-area">
        <span class="user-chip">
          <span class="user-avatar">{{ userInitial }}</span>
          <span class="username">{{ auth.user?.nickname || auth.user?.username }}</span>
        </span>
        <el-button link class="logout-btn" @click="logout">退出</el-button>
      </div>
    </el-header>
    <el-main class="app-main">
      <router-view />
    </el-main>
  </el-container>
</template>

<style scoped>
.app-shell {
  /* 固定视口高度，让 .app-main 成为真正的滚动容器：
     否则文档级滚动 + el-main 的 overflow:auto 会打断后代 position:sticky，
     阅读页的目录/来源侧栏将跟随正文滚走（scroll-spy 同理失效） */
  height: 100vh;
}
.app-header {
  position: sticky;
  top: 0;
  z-index: 100;
  display: flex;
  align-items: center;
  gap: 28px;
  padding: 0 24px;
  border-bottom: 1px solid var(--wb-border);
  background: rgba(255, 255, 255, 0.88);
  backdrop-filter: blur(12px);
  box-shadow: 0 1px 0 rgba(23, 34, 68, 0.03);
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  white-space: nowrap;
  user-select: none;
}
.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  background: var(--wb-gradient);
  color: #fff;
  font-size: 16px;
  font-weight: 700;
  box-shadow: 0 4px 12px rgba(74, 108, 247, 0.35);
}
.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.1;
}
.brand-name {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 0.4px;
  color: var(--wb-text);
}
.brand-desc {
  margin-top: 2px;
  font-size: 11px;
  letter-spacing: 0.5px;
  color: var(--wb-text-muted);
}
.nav-menu {
  flex: 1;
  border-bottom: none;
  background: transparent;
}
.nav-menu :deep(.el-menu-item) {
  height: 36px;
  line-height: 36px;
  margin: 0 2px;
  padding: 0 16px;
  border-radius: 9px;
  border-bottom: none;
  font-size: 14px;
  color: var(--wb-text-muted);
  transition: background 0.16s ease, color 0.16s ease;
}
.nav-menu :deep(.el-menu-item:hover) {
  background: var(--el-fill-color-light);
  color: var(--wb-text);
}
.nav-menu :deep(.el-menu-item.is-active) {
  background: var(--wb-primary-soft);
  color: var(--wb-primary);
  font-weight: 600;
}
.nav-menu :deep(.el-menu-item.is-active::after) {
  display: none;
}
.user-area {
  display: flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
}
.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 4px;
  border: 1px solid var(--wb-border);
  border-radius: 999px;
  background: #fff;
}
.user-avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: var(--wb-primary-soft);
  color: var(--wb-primary);
  font-size: 12px;
  font-weight: 700;
}
.username {
  color: var(--wb-text-muted);
  font-size: 13px;
}
.logout-btn {
  font-size: 13px;
  color: var(--wb-text-muted);
}
.logout-btn:hover {
  color: var(--el-color-danger);
}
.app-main {
  padding: 0;
  background:
    radial-gradient(900px 420px at 8% -8%, rgba(91, 124, 250, 0.1), transparent 60%),
    radial-gradient(760px 380px at 100% 0%, rgba(124, 92, 247, 0.08), transparent 55%),
    var(--wb-bg);
}
</style>
