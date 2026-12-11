import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, authHeaders, ensureKb, ensureUser, isOk, safeJson, uploadDoc, waitDocument } from './lib/common.js';

/**
 * RAG 问答（SSE）压测：并发受 LLM 配额与成本约束，用小并发测「首包与整条流」的时延分布。
 *
 * 注意：每个请求都会真实调用一次大模型（消耗 Token），默认 2 VU / 60s；
 * 想跑更大并发请先确认配额与预算，用 VUS / HOLD 覆盖。
 */
export const options = {
  scenarios: {
    chat: {
      executor: 'constant-vus',
      vus: Number(__ENV.VUS || 2),
      duration: __ENV.HOLD || '60s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.05'],
    'http_req_duration{name:chat_stream}': ['p(95)<30000'],
  },
};

const SAMPLE = open('../../testdata/eval-coffeemaker.txt', 'b');

const QUESTIONS = [
  '咖啡机保修多久？',
  '水箱怎么保养？',
  '进水了还保修吗？',
  '满电能做几杯咖啡？',
];

export function setup() {
  const token = ensureUser();
  const kbId = ensureKb(token);

  const docsRes = http.get(`${BASE_URL}/api/kb/${kbId}/documents?pageNum=1&pageSize=100`,
    { headers: authHeaders(token), tags: { name: 'doc_list' } });
  const body = safeJson(docsRes);
  const docs = body && Array.isArray(body.data) ? body.data : [];
  if (!docs.some((d) => d.status === 'COMPLETED')) {
    const docId = uploadDoc(token, kbId, SAMPLE, 'eval-coffeemaker.txt');
    const status = waitDocument(token, kbId, docId);
    if (status !== 'COMPLETED') {
      throw new Error(`压测语料处理未完成，最终状态=${status}`);
    }
  }

  return { token, kbId };
}

// 每个 VU 复用自己的一条会话，避免会话创建请求混入压测指标
let sessionId = null;

export default function (data) {
  const headers = authHeaders(data.token);

  if (sessionId === null) {
    const created = http.post(`${BASE_URL}/api/chat/sessions`,
      JSON.stringify({ kbId: data.kbId }),
      { headers, tags: { name: 'session_create' } });
    check(created, { '创建会话成功': (r) => isOk(r) });
    const body = safeJson(created);
    sessionId = body && body.data ? body.data.id : null;
    if (sessionId === null) {
      return;
    }
  }

  const question = QUESTIONS[Math.floor(Math.random() * QUESTIONS.length)];
  const res = http.post(`${BASE_URL}/api/chat/sessions/${sessionId}/messages`,
    JSON.stringify({ question }),
    { headers, tags: { name: 'chat_stream' }, timeout: '120s' });

  check(res, {
    '问答返回 200': (r) => r.status === 200,
    '流式内容非空': (r) => typeof r.body === 'string' && r.body.length > 0,
  });

  sleep(Number(__ENV.SLEEP || 2));
}
