<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { register } from '@/api/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ username: '', password: '', nickname: '' })

const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 32, message: '长度 3~32 个字符', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 32, message: '长度 6~32 个字符', trigger: 'blur' }
  ]
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    if (mode.value === 'login') {
      await auth.login(form.username, form.password)
      ElMessage.success('登录成功')
      router.push((route.query.redirect as string) || '/kbs')
    } else {
      await register({ username: form.username, password: form.password, nickname: form.nickname || undefined })
      ElMessage.success('注册成功，请登录')
      mode.value = 'login'
    }
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="glow glow-a" />
    <div class="glow glow-b" />

    <el-card class="login-card">
      <div class="brand-block">
        <div class="brand-mark">W</div>
        <div class="brand-copy">
          <h1 class="title">WiseBase</h1>
          <p class="subtitle">企业级 AI 知识库 · 智能问答与讲解</p>
        </div>
      </div>

      <el-tabs v-model="mode" class="mode-tabs" stretch>
        <el-tab-pane label="登录" name="login" />
        <el-tab-pane label="注册" name="register" />
      </el-tabs>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @keyup.enter="submit">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" size="large" placeholder="请输入用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="form.password"
            size="large"
            type="password"
            show-password
            placeholder="请输入密码"
            autocomplete="current-password"
          />
        </el-form-item>
        <el-form-item v-if="mode === 'register'" label="昵称（可选）">
          <el-input v-model="form.nickname" size="large" placeholder="昵称" />
        </el-form-item>
        <el-button type="primary" size="large" class="submit-btn" :loading="loading" @click="submit">
          {{ mode === 'login' ? '登 录' : '注 册' }}
        </el-button>
      </el-form>

      <p class="foot-tip">
        {{ mode === 'login' ? '还没有账号？切换到「注册」即可创建' : '已有账号？切换到「登录」继续' }}
      </p>
    </el-card>
  </div>
</template>

<style scoped>
.login-page {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  overflow: hidden;
  background:
    radial-gradient(900px 520px at 12% 8%, rgba(91, 124, 250, 0.18), transparent 60%),
    radial-gradient(760px 460px at 90% 92%, rgba(124, 92, 247, 0.16), transparent 60%),
    linear-gradient(160deg, #f7f9ff 0%, #eef2fd 55%, #f6f7fc 100%);
}
.glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(90px);
  opacity: 0.55;
  pointer-events: none;
}
.glow-a {
  width: 340px;
  height: 340px;
  top: -80px;
  left: -60px;
  background: rgba(91, 124, 250, 0.35);
}
.glow-b {
  width: 300px;
  height: 300px;
  right: -60px;
  bottom: -60px;
  background: rgba(124, 92, 247, 0.3);
}
.login-card {
  position: relative;
  z-index: 1;
  width: 400px;
  padding: 12px 16px 6px;
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(14px);
  box-shadow: var(--wb-shadow-lg);
}
.brand-block {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 4px 18px;
}
.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border-radius: 13px;
  background: var(--wb-gradient);
  color: #fff;
  font-size: 22px;
  font-weight: 700;
  box-shadow: 0 8px 20px rgba(74, 108, 247, 0.35);
}
.brand-copy {
  min-width: 0;
}
.title {
  margin: 0;
  font-size: 22px;
  letter-spacing: 1px;
  color: var(--wb-text);
}
.subtitle {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--wb-text-muted);
}
.mode-tabs {
  margin-bottom: 4px;
}
.mode-tabs :deep(.el-tabs__header) {
  margin-bottom: 18px;
}
.mode-tabs :deep(.el-tabs__nav-wrap::after) {
  height: 1px;
  background: var(--wb-border);
}
.mode-tabs :deep(.el-tabs__item) {
  font-size: 14px;
}
.submit-btn {
  width: 100%;
  margin-top: 6px;
  height: 42px;
  font-size: 15px;
  letter-spacing: 2px;
  border-radius: 10px;
  box-shadow: 0 8px 18px rgba(74, 108, 247, 0.28);
}
.foot-tip {
  margin: 14px 0 6px;
  text-align: center;
  font-size: 12px;
  color: var(--wb-text-muted);
}
</style>
