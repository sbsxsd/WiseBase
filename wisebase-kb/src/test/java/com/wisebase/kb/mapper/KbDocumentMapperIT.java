package com.wisebase.kb.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.wisebase.kb.entity.KbDocument;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档 Mapper 集成测试：在真实 MySQL 上验证手写 SQL 的语义。
 *
 * <p>这些 SQL 是 MQ 幂等与看门狗兜底的核心（CAS 状态流转 / 非终态筛选），
 * 单测只能 mock 掉，SQL 本身写错（漏 status 条件、排序反了、终态未排除）测不出来。
 */
@Testcontainers(disabledWithoutDocker = true)
class KbDocumentMapperIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("wisebase")
            .withInitScript("schema-kb-document.sql");

    private static SqlSessionFactory sqlSessionFactory;
    private static JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void initFactory() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbcTemplate = new JdbcTemplate(dataSource);

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("it", new JdbcTransactionFactory(), dataSource));
        configuration.addMapper(KbDocumentMapper.class);
        sqlSessionFactory = new MybatisSqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM kb_document");
    }

    /** 直接落库种子数据，避免走实体映射（历史迁移数据可能缺字段） */
    private long insertDoc(String status, Integer retryCount, LocalDateTime updateTime, int deleted) {
        jdbcTemplate.update("INSERT INTO kb_document "
                        + "(kb_id, tenant_id, doc_name, doc_type, object_key, status, "
                        + "fail_reason, retry_count, update_time, deleted) "
                        + "VALUES (1, 1, 'it.pdf', 'PDF', 'it/object.pdf', ?, NULL, ?, ?, ?)",
                status, retryCount == null ? 0 : retryCount, Timestamp.valueOf(updateTime), deleted);
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM kb_document", Long.class);
    }

    private KbDocumentMapper mapper(SqlSession session) {
        return session.getMapper(KbDocumentMapper.class);
    }

    private String statusOf(long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM kb_document WHERE id = ?", String.class, id);
    }

    @Test
    void casUpdateOnlyTransitionsFromAllowedStates() {
        long id = insertDoc("UPLOADED", 0, LocalDateTime.now(), 0);
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            KbDocumentMapper mapper = mapper(session);

            int first = mapper.casUpdateStatus(id, "PARSING", List.of("UPLOADED"));
            assertEquals(1, first, "从 UPLOADED 流转到 PARSING 应命中");
            assertEquals("PARSING", statusOf(id));

            // 重复投递：状态已是 PARSING，allowed 只含 UPLOADED → 必须被拒绝（MQ 幂等核心）
            int duplicate = mapper.casUpdateStatus(id, "PARSING", List.of("UPLOADED"));
            assertEquals(0, duplicate, "重复投递应返回 0 行，消费者据此丢弃消息");
        }
    }

    @Test
    void casUpdateClearsFailReason() {
        long id = insertDoc("UPLOADED", 0, LocalDateTime.now(), 0);
        jdbcTemplate.update("UPDATE kb_document SET fail_reason = '上次失败原因' WHERE id = ?", id);

        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            mapper(session).casUpdateStatus(id, "PARSING", List.of("UPLOADED"));
        }

        String reason = jdbcTemplate.queryForObject(
                "SELECT fail_reason FROM kb_document WHERE id = ?", String.class, id);
        assertNull(reason, "状态流转必须清空上次失败原因");
    }

    @Test
    void casUpdateIgnoresLogicallyDeletedDocument() {
        long id = insertDoc("UPLOADED", 0, LocalDateTime.now(), 1);

        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            int affected = mapper(session).casUpdateStatus(id, "PARSING", List.of("UPLOADED"));
            assertEquals(0, affected, "已逻辑删除的文档不应被流转");
        }
    }

    @Test
    void resetForWatchdogSkipsTerminalDocuments() {
        long completed = insertDoc("COMPLETED", 0, LocalDateTime.now(), 0);
        long failed = insertDoc("FAILED", 0, LocalDateTime.now(), 0);
        long stuck = insertDoc("PARSING", 2, LocalDateTime.now().minusMinutes(30), 0);

        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            KbDocumentMapper mapper = mapper(session);

            assertEquals(0, mapper.resetForWatchdog(completed), "终态文档不应被看门狗重置");
            assertEquals(0, mapper.resetForWatchdog(failed), "终态文档不应被看门狗重置");
            assertEquals(1, mapper.resetForWatchdog(stuck), "非终态文档应被重置为 UPLOADED");
        }

        assertEquals("UPLOADED", statusOf(stuck));
        Integer retry = jdbcTemplate.queryForObject(
                "SELECT retry_count FROM kb_document WHERE id = ?", Integer.class, stuck);
        assertEquals(3, retry, "看门狗重置应累加 retry_count，作为触发次数上限");
    }

    @Test
    void selectStaleUnfinishedFiltersTerminalAndFreshRows() {
        LocalDateTime now = LocalDateTime.now();
        long staleOld = insertDoc("PARSING", 0, now.minusMinutes(40), 0);
        long staleNew = insertDoc("EMBEDDING", 0, now.minusMinutes(20), 0);
        insertDoc("COMPLETED", 0, now.minusMinutes(60), 0);     // 终态，必须排除
        insertDoc("FAILED", 0, now.minusMinutes(60), 0);        // 终态，必须排除
        insertDoc("SLICING", 0, now.minusMinutes(1), 0);        // 未超阈值，必须排除
        insertDoc("PARSING", 0, now.minusMinutes(60), 1);       // 已删除，必须排除

        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            List<KbDocument> rows = mapper(session)
                    .selectStaleUnfinished(now.minusMinutes(10), 10);

            assertEquals(2, rows.size());
            assertEquals(staleOld, rows.get(0).getId(), "应按 update_time 升序，最久的排最前");
            assertEquals(staleNew, rows.get(1).getId());
        }
    }

    @Test
    void selectStaleUnfinishedRespectsLimit() {
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < 5; i++) {
            insertDoc("PARSING", 0, now.minusMinutes(30 + i), 0);
        }

        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            List<KbDocument> rows = mapper(session)
                    .selectStaleUnfinished(now.minusMinutes(10), 3);
            assertEquals(3, rows.size(), "batch-size 必须生效，避免一次性重投过多任务");
            assertTrue(rows.get(0).getUpdateTime().isBefore(rows.get(1).getUpdateTime()));
        }
    }
}
