import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, authHeaders, ensureKb, ensureUser, isOk, safeJson, uploadDoc, waitDocument } from './lib/common.js';

/**
 * 读链路容量压测：登录后的高频读接口（知识库列表/详情、文档列表、混合检索）。
 *
 * 全部经网关访问，覆盖 Sentinel、Nacos 路由与 kb 服务；
 * 检索请求会真实打到 Milvus + ES + 精排，是读链路中开销最大的接口。
 */
export const options = {
  scenarios: {
    read: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: __ENV.RAMP || '30s', target: Number(__ENV.VUS || 20) },
        { duration: __ENV.HOLD || '60s', target: Number(__ENV.VUS || 20) },
        { duration: '10s', target: 0 },
      ],
      gracefulRampDown: '5s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:kb_list}': ['p(95)<500'],
    'http_req_duration{name:kb_detail}': ['p(95)<300'],
    'http_req_duration{name:doc_list}': ['p(95)<300'],
    'http_req_duration{name:search}': ['p(95)<1500'],
  },
};

const QUERIES = [
  '星尘 XD-200 咖啡机进水了还能保修吗',
  '咖啡机保修多久',
  '水箱怎么除垢保养',
  '咖啡机不出水怎么排查',
  '电池过热保护是什么意思',
  '满电能萃取几杯咖啡',
];

// 初始化阶段读取语料（k6 只允许在 init 上下文 open 文件）
const SAMPLE = open('../../testdata/eval-coffeemaker.txt', 'b');

export function setup() {
  const token = ensureUser();
  const kbId = ensureKb(token);

  // 保证库内有可检索语料：没有已完成文档时上传一份说明书并等待管道跑完
  const docsRes = http.get(`${BASE_URL}/api/kb/${kbId}/documents?pageNum=1&pageSize=100`,
    { headers: authHeaders(token), tags: { name: 'doc_list' } });
  const body = safeJson(docsRes);
  const docs = body && Array.isArray(body.data) ? body.data : [];
  const hasCompleted = docs.some((d) => d.status === 'COMPLETED');
  if (!hasCompleted) {
    const docId = uploadDoc(token, kbId, SAMPLE, 'eval-coffeemaker.txt');
    const status = waitDocument(token, kbId, docId);
    if (status !== 'COMPLETED') {
      throw new Error(`压测语料处理未完成，最终状态=${status}`);
    }
  }

  return { token, kbId };
}

export default function (data) {
  const headers = authHeaders(data.token);

  const list = http.get(`${BASE_URL}/api/kb?pageNum=1&pageSize=10`,
    { headers, tags: { name: 'kb_list' } });
  check(list, { '知识库列表成功': (r) => isOk(r) });

  const detail = http.get(`${BASE_URL}/api/kb/${data.kbId}`,
    { headers, tags: { name: 'kb_detail' } });
  check(detail, { '知识库详情成功': (r) => isOk(r) });

  const docs = http.get(`${BASE_URL}/api/kb/${data.kbId}/documents?pageNum=1&pageSize=10`,
    { headers, tags: { name: 'doc_list' } });
  check(docs, { '文档列表成功': (r) => isOk(r) });

  const search = http.post(`${BASE_URL}/api/search`,
    JSON.stringify({ kbId: data.kbId, query: QUERIES[Math.floor(Math.random() * QUERIES.length)], topK: 5 }),
    { headers, tags: { name: 'search' } });
  check(search, {
    '检索成功': (r) => isOk(r),
    '检索有命中': (r) => {
      const b = safeJson(r);
      return b !== null && Array.isArray(b.data);
    },
  });

  sleep(Number(__ENV.SLEEP || 1));
}
