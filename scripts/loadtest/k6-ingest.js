import { check, sleep } from 'k6';
import { Trend, Rate } from 'k6/metrics';
import { ensureKb, ensureUser, uploadDoc, waitDocument } from './lib/common.js';

/**
 * 上传入库管道压测：上传 → MQ 解析/切片/向量化/索引 → 文档终态。
 *
 * 两个指标分开看：
 *   upload_ms          上传接口响应时间（同步部分：MinIO 落对象 + 建文档记录 + 投递 MQ）
 *   ingest_pipeline_ms 从上传到文档 COMPLETED 的总时长（异步管道吞吐能力）
 * 并发不宜过高：每篇文档都会产生真实 Embedding 调用，量级由 VUS*ITER 控制。
 */
export const options = {
  scenarios: {
    ingest: {
      executor: 'per-vu-iterations',
      vus: Number(__ENV.VUS || 2),
      iterations: Number(__ENV.ITER || 3),
      maxDuration: '10m',
    },
  },
  thresholds: {
    // 上传同步部分必须快；管道总时长受 Embedding 外呼影响，只做观测不设硬阈值
    'http_req_duration{name:upload}': ['p(95)<2000'],
    ingest_failed: ['rate<0.01'],
  },
};

const SAMPLE = open('../../testdata/eval-coffeemaker.txt', 'b');

const uploadTrend = new Trend('upload_ms', true);
const pipelineTrend = new Trend('ingest_pipeline_ms', true);
const failedRate = new Rate('ingest_failed');

export function setup() {
  const token = ensureUser();
  return { token, kbId: ensureKb(token) };
}

export default function (data) {
  const startedAt = Date.now();

  const docId = uploadDoc(data.token, data.kbId, SAMPLE,
    `loadtest-${__VU}-${__ITER}-${startedAt}.txt`);
  const completed = Date.now();
  uploadTrend.add(completed - startedAt);

  const status = waitDocument(data.token, data.kbId, docId);
  const ok = status === 'COMPLETED';
  failedRate.add(!ok);
  if (ok) {
    pipelineTrend.add(Date.now() - startedAt);
  }
  check({ status }, { '文档处理完成': (s) => s.status === 'COMPLETED' });

  sleep(1);
}
