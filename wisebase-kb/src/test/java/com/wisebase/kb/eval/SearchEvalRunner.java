package com.wisebase.kb.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索效果评测器（W6）。
 *
 * <p>纯 HTTP 走真实服务链路（登录 auth → 调 kb /api/search），不依赖 Spring 上下文。
 * 用同一份评测集在不同检索配置（RRF 基线 / +Rerank / 语义切片 / 阈值兜底）下重复执行，
 * 通过指标对比量化每项优化带来的收益。
 *
 * <p>指标定义：
 * <ul>
 *     <li>Recall@5：期望切片（docName 匹配且内容包含全部 mustInclude 关键词）出现在 Top5 的比例；</li>
 *     <li>MRR：首个期望切片排名倒数的平均值，衡量排序质量；</li>
 *     <li>OOR 误答率：超范围问题返回非空结果的比例（接入阈值兜底后应显著下降），
 *         同时输出 Top1 分数分布供 relevance-threshold 选值参考。</li>
 * </ul>
 *
 * <p>运行方式（需先启动 auth/kb 服务并确保评测语料已入库）：
 * <pre>
 * mvn test -Dtest=SearchEvalRunner -Deval=true -Deval.tag=baseline
 * </pre>
 * 可选参数：-Deval.auth-base / eval.kb-base / eval.username / eval.password / eval.report-dir。
 * 报告输出到 docs/eval/report-{tag}.json（UTF-8），控制台仅打印摘要。
 */
@EnabledIfSystemProperty(named = "eval", matches = ".+")
class SearchEvalRunner {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String authBase = System.getProperty("eval.auth-base", "http://localhost:8081");
    private final String kbBase = System.getProperty("eval.kb-base", "http://localhost:8082");
    private final String username = System.getProperty("eval.username", "w5tester");
    private final String password = System.getProperty("eval.password", "w5test123");
    private final String tag = System.getProperty("eval.tag", "baseline");
    private final Path reportDir = Path.of(System.getProperty("eval.report-dir", "../docs/eval"));

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(10)).build();

    // ---------- 评测集结构 ----------

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class EvalSet {
        public int kbId;
        public int topK;
        public List<Case> cases = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class Case {
        public String id;
        public String type;
        public List<String> history;
        public String query;
        public String resolvedQuery;
        public List<Expect> expects = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class Expect {
        public String docName;
        public List<String> mustInclude = new ArrayList<>();
    }

    /** 检索返回的单条命中（对应 kb 服务 SearchHitVO 字段） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    static class Hit {
        public long chunkId;
        public String docName;
        public int seq;
        public String content;
        public double score;
        public Double rerankScore;
    }

    /** 单次评测（一条 query 的一次执行）结果 */
    static class EvalResult {
        String id;
        String type;
        String variant;
        String query;
        List<Integer> firstHitRanks = new ArrayList<>();
        double recall;
        int resultCount;
        double top1Score;
        Double top1RerankScore;
        List<Map<String, Object>> hits = new ArrayList<>();
    }

    @Test
    void run() throws Exception {
        EvalSet evalSet;
        try (var in = getClass().getResourceAsStream("/eval/eval-set.json")) {
            if (in == null) {
                throw new IllegalStateException("classpath 下找不到 /eval/eval-set.json");
            }
            evalSet = MAPPER.readValue(in, EvalSet.class);
        }
        String token = login();
        System.out.printf("[eval] %d cases, kbId=%d, topK=%d, tag=%s%n",
                evalSet.cases.size(), evalSet.kbId, evalSet.topK, tag);

        List<EvalResult> results = new ArrayList<>();
        for (Case c : evalSet.cases) {
            if ("COREF".equals(c.type)) {
                // 指代类分别用原始问题与改写后问题各跑一次，量化 Query 改写的收益
                results.add(evalOne(evalSet, token, c, "raw", c.query));
                results.add(evalOne(evalSet, token, c, "resolved", c.resolvedQuery));
            } else {
                results.add(evalOne(evalSet, token, c, "-", c.query));
            }
            Thread.sleep(200); // 轻微限速，避免触发 embedding 接口限流
        }

        Map<String, List<EvalResult>> byCategory = new LinkedHashMap<>();
        for (EvalResult r : results) {
            byCategory.computeIfAbsent(r.type + (r.variant.isEmpty() ? "" : "-" + r.variant),
                    k -> new ArrayList<>()).add(r);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        System.out.println();
        System.out.println("category            count  recall@5    mrr");
        for (Map.Entry<String, List<EvalResult>> e : byCategory.entrySet()) {
            List<EvalResult> list = e.getValue();
            double recall = list.stream().mapToDouble(r -> r.recall).average().orElse(0);
            double mrr = list.stream()
                    .mapToDouble(r -> r.firstHitRanks.isEmpty() ? 0
                            : r.firstHitRanks.stream().mapToInt(x -> x).min().orElse(0) == 0 ? 0
                            : 1.0 / r.firstHitRanks.stream().mapToInt(x -> x).min().orElse(0))
                    .average().orElse(0);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("count", list.size());
            row.put("recallAt5", round4(recall));
            row.put("mrr", round4(mrr));
            if ("OOR".equals(e.getKey())) {
                double falseRate = list.stream().filter(r -> r.resultCount > 0).count() / (double) list.size();
                double minTop1 = list.stream().mapToDouble(r -> r.top1Score).min().orElse(0);
                double maxTop1 = list.stream().mapToDouble(r -> r.top1Score).max().orElse(0);
                row.put("falseRate", round4(falseRate));
                row.put("top1ScoreMin", round4(minTop1));
                row.put("top1ScoreMax", round4(maxTop1));
                System.out.printf("%-18s %5d  %10.3f (误答率 %.3f, top1 分数 %.4f~%.4f)%n",
                        e.getKey(), list.size(), mrr, falseRate, minTop1, maxTop1);
            } else {
                System.out.printf("%-18s %5d  %8.3f  %7.3f%n", e.getKey(), list.size(), recall, mrr);
            }
            summary.put(e.getKey(), row);
        }

        System.out.println();
        System.out.println("misses:");
        for (EvalResult r : results) {
            boolean miss = "OOR".equals(r.type)
                    ? r.resultCount == 0 // OOR 不存在 miss，仅作误答统计
                    : r.recall < 1.0;
            if (miss && !"OOR".equals(r.type)) {
                System.out.printf("  [%s/%s] %s -> recall=%.2f firstRank=%s%n",
                        r.id, r.variant, r.query, r.recall,
                        r.firstHitRanks.stream().mapToInt(x -> x).min().orElse(0));
            }
        }

        // 报告落盘（UTF-8），供各阶段对比与 README 引用
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("tag", tag);
        report.put("ranAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        report.put("kbId", evalSet.kbId);
        report.put("topK", evalSet.topK);
        report.put("summary", summary);
        report.put("results", results.stream().map(this::toReportRow).toList());
        Files.createDirectories(reportDir);
        Path reportFile = reportDir.resolve("report-" + tag + ".json");
        Files.writeString(reportFile, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(report),
                StandardCharsets.UTF_8);
        System.out.println();
        System.out.println("report -> " + reportFile.toAbsolutePath());
    }

    // ---------- 单条评测 ----------

    private EvalResult evalOne(EvalSet evalSet, String token, Case c, String variant, String query)
            throws Exception {
        List<Hit> hits = search(token, evalSet.kbId, query, evalSet.topK);
        EvalResult r = new EvalResult();
        r.id = c.id;
        r.type = c.type;
        r.variant = variant;
        r.query = query;
        r.resultCount = hits.size();
        // 优先取精排语义相关度（有绝对含义，阈值兜底依据）；降级时回退 RRF 分数
        r.top1Score = hits.isEmpty() ? 0
                : hits.get(0).rerankScore != null ? hits.get(0).rerankScore : hits.get(0).score;
        r.top1RerankScore = hits.isEmpty() ? null : hits.get(0).rerankScore;

        if (!c.expects.isEmpty()) {
            int hitCount = 0;
            for (Expect expect : c.expects) {
                int rank = 0;
                for (int i = 0; i < hits.size(); i++) {
                    Hit h = hits.get(i);
                    if (expect.docName.equals(h.docName) && h.content != null
                            && expect.mustInclude.stream().allMatch(h.content::contains)) {
                        rank = i + 1;
                        break;
                    }
                }
                if (rank > 0) {
                    hitCount++;
                    r.firstHitRanks.add(rank);
                }
                Map<String, Object> hitRow = new LinkedHashMap<>();
                hitRow.put("docName", expect.docName);
                hitRow.put("rank", rank);
                r.hits.add(hitRow);
            }
            r.recall = hitCount / (double) c.expects.size();
        }
        return r;
    }

    // ---------- HTTP ----------

    private String login() throws Exception {
        Map<String, String> body = Map.of("username", username, "password", password);
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder()
                        .uri(URI.create(authBase + "/api/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<?, ?> envelope = MAPPER.readValue(resp.body(), Map.class);
        if (resp.statusCode() != 200 || !Integer.valueOf(200).equals(envelope.get("code"))) {
            throw new IllegalStateException("登录失败: " + resp.body());
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) envelope.get("data");
        return String.valueOf(data.get("token"));
    }

    private List<Hit> search(String token, long kbId, String query, int topK) throws Exception {
        Map<String, Object> body = Map.of("kbId", kbId, "query", query, "topK", topK);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(kbBase + "/api/search"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .timeout(java.time.Duration.ofSeconds(60))
                .POST(BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<?, ?> envelope = MAPPER.readValue(resp.body(), Map.class);
        if (resp.statusCode() != 200 || !Integer.valueOf(200).equals(envelope.get("code"))) {
            throw new IllegalStateException("检索失败 query=" + query + " resp=" + resp.body());
        }
        @SuppressWarnings("unchecked")
        List<Hit> hits = MAPPER.convertValue(envelope.get("data"),
                MAPPER.getTypeFactory().constructCollectionType(List.class, Hit.class));
        return hits;
    }

    // ---------- 序列化 ----------

    private Map<String, Object> toReportRow(EvalResult r) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", r.id);
        row.put("type", r.type);
        row.put("variant", r.variant);
        row.put("query", r.query);
        row.put("resultCount", r.resultCount);
        row.put("recall", round4(r.recall));
        int minRank = r.firstHitRanks.stream().mapToInt(x -> x).min().orElse(0);
        row.put("firstHitRank", minRank);
        row.put("top1Score", round4(r.top1Score));
        row.put("top1RerankScore", r.top1RerankScore == null ? null : round4(r.top1RerankScore));
        row.put("expects", r.hits);
        return row;
    }

    private double round4(double v) {
        return Math.round(v * 10000) / 10000.0;
    }
}
