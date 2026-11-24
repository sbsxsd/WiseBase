<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'
import type { UploadFile, UploadFiles, UploadRequestOptions } from 'element-plus'
import { uploadDoc } from '@/api/kb'

/**
 * 拖拽多文件上传：el-upload 默认的 action 方式不方便带 JWT 头，
 * 因此用 http-request 完全接管上传调用（走 axios 实例），
 * 逐个上传并汇总结果；上传成功即返回（状态 UPLOADED），
 * 后续状态流转交给父组件的轮询展示。
 */
const props = defineProps<{ kbId: number }>()
const emit = defineEmits<{ uploaded: [] }>()

/** WEB-03：前端硬校验单文件大小（后端 multipart 上限同为 50MB） */
const MAX_SIZE_MB = 50

function beforeUpload(file: File) {
  if (file.size > MAX_SIZE_MB * 1024 * 1024) {
    ElMessage.error(`「${file.name}」超过 ${MAX_SIZE_MB}MB 上限，已取消上传`)
    return false
  }
  return true
}

function customRequest(option: UploadRequestOptions) {
  return uploadDoc(props.kbId, option.file as File)
    .then((body) => option.onSuccess?.(body))
    .catch((err) => option.onError?.(err))
}

function onChange(_file: UploadFile, files: UploadFiles) {
  // 有文件还在传就等最后一份传完再汇总
  if (files.some((f) => f.status === 'uploading')) return
  const ok = files.filter((f) => f.status === 'success')
  const fail = files.filter((f) => f.status === 'fail')
  if (ok.length) ElMessage.success(`成功上传 ${ok.length} 个文件，解析已在后台进行`)
  if (fail.length) ElMessage.error(`${fail.length} 个文件上传失败`)
  if (ok.length) emit('uploaded')
}
</script>

<template>
  <el-upload
    drag
    multiple
    :http-request="customRequest"
    :before-upload="beforeUpload"
    :show-file-list="true"
    accept=".pdf,.docx,.md,.txt,.html"
    @change="onChange"
  >
    <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
    <div class="el-upload__text">拖拽文件到此处，或 <em>点击选择</em></div>
    <template #tip>
      <div class="el-upload__tip">支持 PDF / Word（docx）/ Markdown / TXT / HTML，单文件 ≤ 50MB；上传后自动进入解析管道</div>
    </template>
  </el-upload>
</template>
