package com.linpj.novel.create.module.kb.ingest;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 统一索引入口（WIKI_RAG_UNIFIED_PLAN §4.2：写 chunk + 写向量 + 删除向量的唯一通道）
 *
 * <p>设计约束：
 * <ul>
 *   <li>novel_rag_chunk 是权威记录；vector_store 只是索引投影（可按 chunk 表重建）；</li>
 *   <li>metadata 契约（§3.3）：bookId / chunkId / kind 必填且为数值——书级过滤与证据回指的命门；</li>
 *   <li>删除一律按 metadata 过滤（sourceId / bookId+chapterNum+kind），禁止按 content 模糊删。</li>
 * </ul>
 *
 * @author HL
 */
@Service
public class EmbeddingIndexService {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(EmbeddingIndexService.class);

    /** KINDSETTING */
    public static final String KIND_SETTING = "SETTING";
    /** KINDCHAPTER */
    public static final String KIND_CHAPTER = "CHAPTER";
    /** KINDREFERENCE */
    public static final String KIND_REFERENCE = "REFERENCE";

    /** 块可见状态 */
    private static final String STATUS_READY = "READY";
    /** 块写入中状态（向量化完成并原子切流前对外不可见） */
    private static final String STATUS_PENDING = "PENDING";
    /** 单次向量/块 ID IN 批量上限，避免超大文件拼出过长 SQL */
    private static final int VECTOR_DELETE_BATCH_SIZE = 200;

    /** 块映射器 */
    private final NovelRagChunkMapper chunkMapper;
    /** 向量存储 */
    private final PgVectorStore vectorStore;
    /** Chunking服务 */
    private final ChunkingService chunkingService;
    /** 短事务模板（单测无事务管理器时为 null，直接执行回调） */
    private final TransactionTemplate txTemplate;

    /** 嵌入向量模型 */
    @Value("${spring.ai.openai.embedding.options.model:unknown}")
    private String embeddingModel;

    /** 嵌入向量Dim */
    @Value("${spring.ai.openai.embedding.options.dimensions:1024}")
    private int embeddingDim;

    public EmbeddingIndexService(NovelRagChunkMapper chunkMapper,
                                 PgVectorStore vectorStore,
                                 ChunkingService chunkingService) {
        this(chunkMapper, vectorStore, chunkingService, null);
    }

    @Autowired
    public EmbeddingIndexService(NovelRagChunkMapper chunkMapper,
                                 PgVectorStore vectorStore,
                                 ChunkingService chunkingService,
                                 ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.chunkingService = chunkingService;
        PlatformTransactionManager txManager = txManagerProvider == null ? null : txManagerProvider.getIfAvailable();
        this.txTemplate = txManager == null ? null : new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------
    // 素材入库（REFERENCE）
    // ------------------------------------------------------------------

    /**
     * 素材文本入库：Write-New-Then-Swap（短事务落 PENDING → 事务外写向量 → 短事务原子切流 → 尽力清旧向量）。
     * 避免向量化 HTTP 长占数据库连接，并保证替换失败时不损伤旧 READY 素材。
     *
     * @return 本次入库块数（0 = 空文本或 sourceId 缺失，不改动旧数据）
     */
    public int indexSourceContent(Long bookId, Long sourceId, String content) {
        if (sourceId == null) {
            return 0;
        }
        return indexTyped(bookId, null, sourceId, null, null, KIND_REFERENCE, null, content);
    }

    // ------------------------------------------------------------------
    // Wiki 页卡入库（SETTING：检索路由主路径数据源）
    // ------------------------------------------------------------------

    /**
     * 正典页 canonical 切块入库（pageId 打标，供实体定位→锚点下钻）。
     * 采用 Write-New-Then-Swap 幂等替换，不将向量化 HTTP 包进数据库事务。
     *
     * @return 本次入库块数
     */
    public int indexSettingContent(Long bookId, Long pageId, String canonical) {
        if (pageId == null) {
            return 0;
        }
        return indexTyped(bookId, pageId, null, null, null, KIND_SETTING, null, canonical);
    }

    /** 删除本书全部 SETTING 块与向量（页卡重建前置） */
    public void deleteSettingChunks(Long bookId) {
        if (bookId == null) {
            return;
        }
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        deleteVectors(b.and(b.eq("bookId", bookId), b.eq("kind", KIND_SETTING)).build());
        chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId)
                .eq(NovelRagChunk::getChunkType, KIND_SETTING));
    }

    // ------------------------------------------------------------------
    // 章节定稿回灌（CHAPTER，Write-New-Then-Swap 幂等替换）
    // ------------------------------------------------------------------

    /** 该章 READY 状态的 CHAPTER 块是否存在（定稿消费者判断「上次回灌是否缺失」的廉价探针，走 book+chapter 索引） */
    public boolean hasChapterChunks(Long bookId, Integer chapterNum) {
        if (bookId == null || chapterNum == null) {
            return false;
        }
        return chunkMapper.selectCount(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId)
                .eq(NovelRagChunk::getChapterNum, chapterNum)
                .eq(NovelRagChunk::getChunkType, KIND_CHAPTER)
                .eq(NovelRagChunk::getStatus, STATUS_READY)) > 0;
    }

    /**
     * 章节终稿入库：按 (bookId, chapterNum, CHAPTER) 走 Write-New-Then-Swap 幂等替换。
     *
     * @return 本次入库块数（0 = 空文本或章号不可得，跳过不报错）
     */
    public int indexChapter(Long bookId, Integer chapterNum, String content) {
        if (bookId == null || chapterNum == null || content == null || content.isBlank()) {
            return 0;
        }
        return indexTyped(bookId, null, null, null, null, KIND_CHAPTER, chapterNum, content);
    }

    /**
     * 通用入库（Write-New-Then-Swap，零 DDL 变更）：
     * <ol>
     *   <li>短事务 T1：以 {@code status=PENDING} 和负序号 {@code -(seq+1)} 插入新块，避开现有唯一索引；</li>
     *   <li>事务外：按契约打 metadata 并调用 {@code vectorStore.add}；若失败则尽力清理新向量并在短事务中仅删新 PENDING 行后原样上抛；</li>
     *   <li>短事务 T2：查出同域旧块 ID → 删除同域非 PENDING 旧块 → 将新块翻正 seq 并置为 READY；</li>
     *   <li>提交后：按 200 条/批尽力删除旧 chunkId 对应的向量。</li>
     * </ol>
     * kind 决定唯一域（REFERENCE=sourceId / SETTING=pageId / CHAPTER=book+chapter）。
     */
    private int indexTyped(Long bookId, Long pageId, Long sourceId, Long anchorId,
                           Long unused, String kind, Integer chapterNum, String content) {
        List<ChunkingService.Chunk> chunks = chunkingService.chunk(content);
        if (chunks.isEmpty()) {
            return 0;
        }
        List<NovelRagChunk> rows = new ArrayList<>(chunks.size());
        for (ChunkingService.Chunk chunk : chunks) {
            NovelRagChunk row = new NovelRagChunk();
            row.setBookId(bookId);
            row.setPageId(pageId);
            row.setSourceId(sourceId);
            row.setAnchorId(anchorId);
            row.setChunkType(kind);
            row.setChapterNum(chapterNum);
            // 暂存负序号以避开 uk_rag_chunk_source_seq / uk_rag_chunk_chapter_seq，待切流时无损翻正
            row.setSeq(-(chunk.seq() + 1));
            row.setContent(chunk.content());
            row.setTokenCount(chunk.tokenCount());
            row.setEmbeddingModel(embeddingModel);
            row.setStatus(STATUS_PENDING);
            rows.add(row);
        }

        // T1：仅持久化 PENDING 行以获取自增 chunkId，不持有连接等待 Embedding HTTP
        inTransaction(() -> {
            for (NovelRagChunk row : rows) {
                chunkMapper.insert(row);
            }
        });
        List<Long> newChunkIds = rows.stream()
                .map(NovelRagChunk::getId)
                .filter(Objects::nonNull)
                .toList();

        List<Document> documents = new ArrayList<>(rows.size());
        for (NovelRagChunk row : rows) {
            documents.add(new Document(row.getContent(), buildMetadata(row)));
        }
        try {
            vectorStore.add(documents);
        } catch (RuntimeException e) {
            compensatePending(newChunkIds, e);
            throw e;
        }

        // T2：原子切流；先删旧块再翻正新序号，满足非延迟唯一索引约束
        List<Long> oldChunkIds = new ArrayList<>();
        inTransaction(() -> {
            List<NovelRagChunk> oldRows = chunkMapper.selectList(
                    scopeWrapper(bookId, pageId, sourceId, kind, chapterNum)
                            .select(NovelRagChunk::getId)
                            .ne(NovelRagChunk::getStatus, STATUS_PENDING));
            if (oldRows != null) {
                for (NovelRagChunk old : oldRows) {
                    if (old.getId() != null) {
                        oldChunkIds.add(old.getId());
                    }
                }
            }
            chunkMapper.delete(scopeWrapper(bookId, pageId, sourceId, kind, chapterNum)
                    .ne(NovelRagChunk::getStatus, STATUS_PENDING));
            for (NovelRagChunk row : rows) {
                int targetSeq = -(row.getSeq() + 1);
                chunkMapper.update(null, new LambdaUpdateWrapper<NovelRagChunk>()
                        .eq(NovelRagChunk::getId, row.getId())
                        .eq(NovelRagChunk::getStatus, STATUS_PENDING)
                        .set(NovelRagChunk::getSeq, targetSeq)
                        .set(NovelRagChunk::getStatus, STATUS_READY));
                row.setSeq(targetSeq);
                row.setStatus(STATUS_READY);
            }
        });

        deleteVectorsByChunkIdsBestEffort(oldChunkIds, "旧 chunk 向量清理");
        log.info("RAG 入库: bookId={}, kind={}, chunks={}", rows.get(0).getBookId(),
                rows.get(0).getChunkType(), rows.size());
        return rows.size();
    }

    // ------------------------------------------------------------------
    // 删除（级联清理 chunk 行 + 向量）
    // ------------------------------------------------------------------

    /** 删除某素材的全部块与向量 */
    public void deleteSource(Long sourceId) {
        if (sourceId == null) {
            return;
        }
        deleteVectors(new FilterExpressionBuilder().eq("sourceId", sourceId).build());
        chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getSourceId, sourceId));
    }

    /** 删除某章全部章节块与向量（幂等重灌前置） */
    public void deleteChapter(Long bookId, Integer chapterNum) {
        if (bookId == null || chapterNum == null) {
            return;
        }
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        deleteVectors(b.and(b.and(b.eq("bookId", bookId), b.eq("chapterNum", chapterNum)),
                b.eq("kind", KIND_CHAPTER)).build());
        chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId)
                .eq(NovelRagChunk::getChapterNum, chapterNum)
                .eq(NovelRagChunk::getChunkType, KIND_CHAPTER));
    }

    /** 删除某书全部块与向量（知识库整库删除/重建用） */
    public void deleteBook(Long bookId) {
        if (bookId == null) {
            return;
        }
        deleteVectors(new FilterExpressionBuilder().eq("bookId", bookId).build());
        chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId));
    }

    /** 本书 READY 块数（诊断/前端统计） */
    public long countChunks(Long bookId) {
        if (bookId == null) {
            return 0;
        }
        return chunkMapper.selectCount(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId)
                .eq(NovelRagChunk::getStatus, STATUS_READY));
    }

    // ------------------------------------------------------------------
    // 内部：事务包装、作用域过滤、补偿与打标
    // ------------------------------------------------------------------

    private void inTransaction(Runnable action) {
        if (txTemplate == null) {
            action.run();
            return;
        }
        txTemplate.executeWithoutResult(status -> action.run());
    }

    private LambdaQueryWrapper<NovelRagChunk> scopeWrapper(Long bookId, Long pageId, Long sourceId,
                                                           String kind, Integer chapterNum) {
        if (KIND_REFERENCE.equals(kind)) {
            return new LambdaQueryWrapper<NovelRagChunk>().eq(NovelRagChunk::getSourceId, sourceId);
        }
        if (KIND_SETTING.equals(kind)) {
            return new LambdaQueryWrapper<NovelRagChunk>().eq(NovelRagChunk::getPageId, pageId);
        }
        if (KIND_CHAPTER.equals(kind)) {
            return new LambdaQueryWrapper<NovelRagChunk>()
                    .eq(NovelRagChunk::getBookId, bookId)
                    .eq(NovelRagChunk::getChapterNum, chapterNum)
                    .eq(NovelRagChunk::getChunkType, KIND_CHAPTER);
        }
        throw new IllegalArgumentException("未知的 chunk 类型: " + kind);
    }

    /** 向量写入失败时仅补偿删除本次新增的 PENDING 向量与块行，保留同域既有 READY 数据 */
    private void compensatePending(List<Long> newChunkIds, RuntimeException original) {
        if (newChunkIds.isEmpty()) {
            return;
        }
        deleteVectorsByChunkIdsBestEffort(newChunkIds, "新 PENDING 向量补偿");
        try {
            inTransaction(() -> {
                for (List<Long> batch : partition(newChunkIds, VECTOR_DELETE_BATCH_SIZE)) {
                    chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                            .in(NovelRagChunk::getId, batch)
                            .eq(NovelRagChunk::getStatus, STATUS_PENDING));
                }
            });
        } catch (Exception cleanupEx) {
            log.warn("PENDING chunk 行补偿删除失败: count={}, err={}", newChunkIds.size(), cleanupEx.getMessage());
            original.addSuppressed(cleanupEx);
        }
    }

    /** 按 chunkId 分批尽力删除向量，单批失败不阻断后续批次且不覆盖主流程异常 */
    private void deleteVectorsByChunkIdsBestEffort(List<Long> chunkIds, String scene) {
        if (chunkIds.isEmpty()) {
            return;
        }
        for (List<Long> batch : partition(chunkIds, VECTOR_DELETE_BATCH_SIZE)) {
            Filter.Expression filter = new FilterExpressionBuilder()
                    .in("chunkId", new ArrayList<Object>(batch))
                    .build();
            try {
                vectorStore.delete(filter);
            } catch (Exception e) {
                log.warn("{}失败（已跳过继续）: batchSize={}, err={}", scene, batch.size(), e.getMessage());
            }
        }
    }

    private static List<List<Long>> partition(List<Long> ids, int batchSize) {
        List<List<Long>> batches = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += batchSize) {
            batches.add(ids.subList(i, Math.min(ids.size(), i + batchSize)));
        }
        return batches;
    }

    /**
     * metadata 契约（§3.3）：bookId / chunkId / kind 必填；数值一律 Long（JSON number）。
     * 数值类型是过滤命中的命门——写字符串会导致书级过滤恒空（历史缺陷，勿回退）。
     */
    Map<String, Object> buildMetadata(NovelRagChunk row) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("bookId", row.getBookId());
        if (row.getId() != null) {
            metadata.put("chunkId", row.getId());
        }
        metadata.put("kind", row.getChunkType());
        if (row.getSourceId() != null) {
            metadata.put("sourceId", row.getSourceId());
        }
        if (row.getPageId() != null) {
            metadata.put("pageId", row.getPageId());
        }
        if (row.getAnchorId() != null) {
            metadata.put("anchorId", row.getAnchorId());
        }
        if (row.getChapterNum() != null) {
            metadata.put("chapterNum", row.getChapterNum());
        }
        metadata.put("embeddingModel", embeddingModel);
        metadata.put("dim", embeddingDim);
        return metadata;
    }

    /** 删除向量 */
    private void deleteVectors(Filter.Expression filterExpression) {
        try {
            vectorStore.delete(filterExpression);
        } catch (Exception e) {
            // 不再静默吞：残留向量带已删 chunk 的 chunkId 仍可能被相似度召回成陈旧证据；
            // 上抛让调用方（消费者 nack / 事务回滚 chunk 行删除）走重试，成功路径上无陈旧残留
            throw new IllegalStateException("向量删除失败: filter=" + filterExpression, e);
        }
    }

    /** 排序稳定输出（诊断用，仅含 READY 块） */
    public Map<Long, List<NovelRagChunk>> groupByChapter(Long bookId) {
        Map<Long, List<NovelRagChunk>> result = new LinkedHashMap<>();
        chunkMapper.selectList(new LambdaQueryWrapper<NovelRagChunk>()
                        .eq(NovelRagChunk::getBookId, bookId)
                        .eq(NovelRagChunk::getChunkType, KIND_CHAPTER)
                        .eq(NovelRagChunk::getStatus, STATUS_READY)
                        .orderByAsc(NovelRagChunk::getChapterNum))
                .forEach(chunk -> result.computeIfAbsent(
                        chunk.getChapterNum() == null ? -1L : chunk.getChapterNum().longValue(),
                        k -> new ArrayList<>()).add(chunk));
        return result;
    }
}
