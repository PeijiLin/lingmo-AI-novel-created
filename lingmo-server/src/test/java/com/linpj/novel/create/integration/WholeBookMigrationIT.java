package com.linpj.novel.create.integration;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整书集成门禁首批用例（P2-0.1）：
 * 隔离 PostgreSQL 16 上按部署顺序应用基础 DDL 与整书迁移，验证：
 * 迁移可重复执行（幂等）、M11 结算重试列存在、章节结算版本唯一约束与每书活跃任务约束生效。
 *
 * 运行：mvn -Pwhole-book-integration verify（需 Docker；默认 mvn test 不执行本类）。
 */
@Testcontainers
class WholeBookMigrationIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final List<String> DEPLOYMENT_ORDER = List.of(
            "sql/base_schema.sql",
            "sql/character_cards.sql",
            "sql/multi_agent.sql",
            "sql/wiki_rag.sql",
            "sql/chapter_content_revision.sql",
            "sql/chapter_publication_identity.sql",
            "sql/creation_task_result.sql",
            "sql/whole_book_creation.sql",
            "sql/book_director.sql",
            "sql/book_author_requests.sql",
            "sql/book_dialogue_hitl.sql",
            "sql/book_volumes.sql",
            "sql/book_dependencies.sql",
            "sql/book_volume_review.sql",
            "sql/rag_warning.sql",
            "sql/creation_task_cancel.sql",
            "sql/chapter_settlement_index.sql"
    );

    @Test
    void migrationsApplyIdempotentlyAndExposeSettlementContract() throws Exception {
        try (Connection db = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            for (String script : DEPLOYMENT_ORDER) {
                apply(db, script);
            }
            // 幂等重放：整书迁移与前置迁移重复执行不得报错
            apply(db, "sql/whole_book_creation.sql");
            apply(db, "sql/book_director.sql");
            apply(db, "sql/book_author_requests.sql");
            apply(db, "sql/book_dialogue_hitl.sql");
            apply(db, "sql/book_volumes.sql");
            apply(db, "sql/book_dependencies.sql");
            apply(db, "sql/book_volume_review.sql");
            apply(db, "sql/rag_warning.sql");
            apply(db, "sql/creation_task_cancel.sql");
            apply(db, "sql/chapter_settlement_index.sql");
            apply(db, "sql/chapter_content_revision.sql");

            assertColumn(db, "chapter_settlement", "core_failure");
            assertColumn(db, "chapter_settlement", "rag_attempts");
            assertColumn(db, "chapter_settlement", "rag_retry_at");
            assertColumn(db, "chapter_settlement", "wiki_attempts");
            assertColumn(db, "chapter_settlement", "wiki_retry_at");
            // 书级 RAG 警告（Embedding 鉴权失败显式提示）
            assertColumn(db, "book_creation_book_state", "rag_warning_code");
            assertColumn(db, "book_creation_book_state", "rag_warning_message");
            assertColumn(db, "book_creation_book_state", "rag_warning_at");
            assertUniqueIndex(db, "chapter_settlement", "chapter_id", "content_revision");
            assertUniqueIndex(db, "book_creation_run", "book_id");
            // A2 导演决策账本：回合唯一（重投不重开回合）与执行任务唯一
            assertColumn(db, "book_creation_director_decision", "expected_blackboard_revision");
            assertColumn(db, "book_creation_director_decision", "input_fingerprint");
            assertUniqueIndex(db, "book_creation_director_decision", "run_id", "round_no");
            assertUniqueIndex(db, "book_creation_director_decision", "execution_task_id");
            // A4 作者请求与规划提案：稳定请求 ID、挂起步骤绑定、每任务一个待处理卡点
            assertColumn(db, "book_creation_author_request", "suspended_step_no");
            assertColumn(db, "book_creation_author_request", "chapter_key");
            assertUniqueIndex(db, "book_creation_author_request", "request_id");
            assertUniqueIndex(db, "book_creation_author_request", "run_id");
            assertUniqueIndex(db, "book_creation_plan_proposal", "proposal_id");
            assertUniqueIndex(db, "book_creation_plan_proposal", "run_id");
            // HITL：问询卡选项/开场白、提案裁定备注、对话消息幂等索引
            assertColumn(db, "book_creation_author_request", "intro");
            assertColumn(db, "book_creation_author_request", "options");
            assertColumn(db, "book_creation_author_request", "allow_other");
            assertColumn(db, "book_creation_author_request", "reply_option_id");
            assertColumn(db, "book_creation_plan_proposal", "resolution_note");
            assertColumn(db, "book_creation_dialogue_message", "client_message_id");
            assertUniqueIndex(db, "book_creation_dialogue_message", "message_id");
            assertUniqueIndex(db, "book_creation_dialogue_message", "run_id", "client_message_id");
            // L1 分卷：卷键/卷序/区间唯一，章卡可绑定卷键
            assertColumn(db, "book_creation_plan_chapter", "volume_key");
            assertUniqueIndex(db, "book_creation_plan_volume", "plan_id", "volume_key");
            assertUniqueIndex(db, "book_creation_plan_volume", "plan_id", "volume_no");
            // L5 卷末审查：版本化报告行、输入冻结与单在途部分唯一索引
            assertColumn(db, "book_creation_volume_review", "input_fingerprint");
            assertColumn(db, "book_creation_volume_review", "input_digest");
            assertColumn(db, "book_creation_volume_review", "execution_task_id");
            assertUniqueIndex(db, "book_creation_volume_review", "run_id", "start_ordinal", "end_ordinal", "version");
            assertUniqueIndex(db, "book_creation_volume_review", "run_id");
            // 协作式取消：creation_task.cancel_requested
            assertColumn(db, "creation_task", "cancel_requested");
            // 结算热路径索引：级联唤醒/补偿扫描按 (book_id, ordinal) 定位
            assertIndex(db, "chapter_settlement", "ix_chapter_settlement_book_ordinal");
            assertIndex(db, "chapter_settlement", "ix_chapter_settlement_unsettled");
        }
    }

    private static void apply(Connection db, String script) throws Exception {
        // multi_agent.sql 是 GBK 编码（见 AGENTS.md），严格 UTF-8 失败时回退 GB18030 解码。
        byte[] bytes = Files.readAllBytes(Path.of(script));
        String sql;
        try {
            sql = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            sql = new String(bytes, java.nio.charset.Charset.forName("GB18030"));
        }
        try (Statement statement = db.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void assertColumn(Connection db, String table, String column) throws Exception {
        try (var ps = db.prepareStatement("""
                SELECT 1 FROM information_schema.columns
                WHERE table_schema='public' AND table_name=? AND column_name=?
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), table + "." + column + " 缺失");
            }
        }
    }

    /** 断言存在指定名称的索引 */
    private static void assertIndex(Connection db, String table, String indexName) throws Exception {
        try (var ps = db.prepareStatement("""
                SELECT 1 FROM pg_indexes
                WHERE schemaname='public' AND tablename=? AND indexname=?
                """)) {
            ps.setString(1, table);
            ps.setString(2, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), table + " 缺少索引 " + indexName);
            }
        }
    }

    /** 断言存在覆盖指定列集合的唯一索引（列集合按给定顺序出现在 indexdef 中） */
    private static void assertUniqueIndex(Connection db, String table, String... columns) throws Exception {
        String needle = "(" + String.join(", ", columns) + ")";
        try (var ps = db.prepareStatement("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname='public' AND tablename=? AND indexdef LIKE '%UNIQUE%'
                """)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                boolean found = false;
                while (rs.next()) {
                    String def = rs.getString(1);
                    if (def != null && def.contains(needle)) {
                        found = true;
                        break;
                    }
                }
                assertTrue(found, table + " 缺少唯一索引 " + needle);
            }
        }
    }
}
