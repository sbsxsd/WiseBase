<script setup lang="ts">
import { ref } from 'vue'
import TenantQuotaPanel from '@/components/admin/TenantQuotaPanel.vue'
import ModelConfigPanel from '@/components/admin/ModelConfigPanel.vue'
import UsageReportPanel from '@/components/admin/UsageReportPanel.vue'

/**
 * 管理后台：租户配额 / 模型配置 / 用量报表。
 * 仅 ADMIN 可进入（路由守卫 + 后端 @RequireRole 双重校验）。
 */
const activeTab = ref('tenants')
</script>

<template>
  <div class="admin-page">
    <div class="page-head">
      <div>
        <h2 class="page-title">管理后台</h2>
        <p class="page-sub">配额调整、模型配置与用量报表；修改后聊天与知识库服务将自动生效</p>
      </div>
    </div>

    <el-card shadow="never" class="admin-card">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="租户配额" name="tenants" lazy>
          <TenantQuotaPanel />
        </el-tab-pane>
        <el-tab-pane label="模型配置" name="models" lazy>
          <ModelConfigPanel />
        </el-tab-pane>
        <el-tab-pane label="用量报表" name="usage" lazy>
          <UsageReportPanel />
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<style scoped>
.admin-page {
  max-width: 1280px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.page-title {
  margin: 0;
  font-size: 22px;
  font-weight: 650;
  color: var(--wb-text);
}
.page-sub {
  margin: 6px 0 0;
  color: var(--wb-text-muted);
  font-size: 13px;
}
.admin-card {
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius);
}
</style>
