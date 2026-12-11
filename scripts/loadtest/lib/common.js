import http from 'k6/http';
import { sleep } from 'k6';

/**
 * 压测公共库：统一走网关（覆盖 Sentinel 限流、Nacos 路由与下游服务）。
 *
 * 环境变量：
 *   BASE_URL  默认 http://localhost:8080
 *   LT_USER / LT_PASS  压测账号（首次自动注册，之后直接登录）
 *   LT_KB     压测知识库名称（不存在时自动创建）
 */
export const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
export const USERNAME = __ENV.LT_USER || 'lt_loadtest';
export const PASSWORD = __ENV.LT_PASS || 'Lt@LoadTest2025';
export const KB_NAME = __ENV.LT_KB || '压测知识库';

const JSON_HEADERS = { 'Content-Type': 'application/json' };

export function authHeaders(token) {
  return { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` };
}

export function safeJson(res) {
  try {
    return res.json();
  } catch (e) {
    return null;
  }
}

export function isOk(res) {
  const body = safeJson(res);
  return res.status === 200 && body !== null && body.code === 200;
}

/** 注册压测账号（已存在时业务码非 200，忽略），随后登录拿 JWT */
export function ensureUser() {
  http.post(`${BASE_URL}/api/auth/register`,
    JSON.stringify({ username: USERNAME, password: PASSWORD, nickname: '压测账号' }),
    { headers: JSON_HEADERS, tags: { name: 'register' } });

  const login = http.post(`${BASE_URL}/api/auth/login`,
    JSON.stringify({ username: USERNAME, password: PASSWORD }),
    { headers: JSON_HEADERS, tags: { name: 'login' } });
  const body = safeJson(login);
  const token = body && body.data && body.data.token;
  if (!token) {
    throw new Error(`压测账号登录失败：status=${login.status} body=${login.body}`);
  }
  return token;
}

/** 确保压测知识库存在，返回 kbId */
export function ensureKb(token) {
  const res = http.get(`${BASE_URL}/api/kb?pageNum=1&pageSize=50`,
    { headers: authHeaders(token), tags: { name: 'kb_list' } });
  const body = safeJson(res);
  const list = body && Array.isArray(body.data) ? body.data : [];
  const hit = list.find((kb) => kb.name === KB_NAME);
  if (hit) {
    return hit.id;
  }

  const created = http.post(`${BASE_URL}/api/kb`,
    JSON.stringify({ name: KB_NAME, description: '性能压测专用（脚本自动创建）', visibility: 'PRIVATE' }),
    { headers: authHeaders(token), tags: { name: 'kb_create' } });
  const createdBody = safeJson(created);
  if (!createdBody || createdBody.code !== 200 || !createdBody.data) {
    throw new Error(`创建压测知识库失败：status=${created.status} body=${created.body}`);
  }
  return createdBody.data.id;
}

/** 上传文档，返回文档 id */
export function uploadDoc(token, kbId, bytes, filename) {
  const res = http.post(`${BASE_URL}/api/kb/${kbId}/documents`,
    { file: http.file(bytes, filename, 'text/plain') },
    { headers: { Authorization: `Bearer ${token}` }, tags: { name: 'upload' } });
  const body = safeJson(res);
  if (!body || body.code !== 200 || !body.data) {
    throw new Error(`上传失败：status=${res.status} body=${res.body}`);
  }
  return body.data.id;
}

/** 轮询文档状态直到终态（COMPLETED / FAILED），返回最终状态 */
export function waitDocument(token, kbId, docId, timeoutMs = 180000) {
  const deadline = Date.now() + timeoutMs;
  let status = 'UNKNOWN';
  while (Date.now() < deadline) {
    const res = http.get(`${BASE_URL}/api/kb/${kbId}/documents?pageNum=1&pageSize=100`,
      { headers: authHeaders(token), tags: { name: 'doc_list' } });
    const body = safeJson(res);
    const list = body && Array.isArray(body.data) ? body.data : [];
    const doc = list.find((d) => String(d.id) === String(docId));
    if (doc) {
      status = doc.status;
      if (status === 'COMPLETED' || status === 'FAILED') {
        return status;
      }
    }
    sleep(1);
  }
  return status;
}
