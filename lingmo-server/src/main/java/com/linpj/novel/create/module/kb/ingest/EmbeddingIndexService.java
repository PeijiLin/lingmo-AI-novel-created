package com.linpj.novel.create.module.kb.ingest;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    /** 块映射器 */
    private final NovelRagChunkMapper chunkMapper;
    /** 向量存储 */
    private final PgVectorStore vectorStore;
    /** Chunking服务 */
    private final ChunkingService chunkingService;

    /** 嵌入向量模型 */
    @Value("${spring.ai.openai.embedding.options.model:unknown}")
    private String embeddingModel;

    /** 嵌入向量Dim */
    @Value("${spring.ai.openai.embedding.options.dimensions:1024}")
    private int embeddingDim;

    public EmbeddingIndexService(NovelRagChunkMapper chunkMapper,
                                 PgVectorStore vectorStore,
                                 ChunkingService chunkingService) {
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.chunkingService = chunkingService;
    }

    // ------------------------------------------------------------------
    // 素材入库（REFERENCE）
    // ------------------------------------------------------------------

    /**
     * 素材文本入库：切块 → 写 chunk 行 → 写向量（metadata 全打标）。
     * 同一 source 已有块时先清旧（重传替换语义）。
     *
     * @return 本次入库块数（0 = 空文本，调用方应将 source 标记 FAILED）
     */
    @Transactional(rollbackFor = Exception.class)
    public int indexSourceContent(Long bookId, Long sourceId, String content) {
        deleteSource(sourceId);
        return indexTyped(bookId, null, sourceId, null, null, KIND_REFERENCE, null, content);
    }

    // ------------------------------------------------------------------
    // Wiki 页卡入库（SETTING：检索路由主路径数据源）
    // ------------------------------------------------------------------

    /**
     * 正典页 canonical 切块入库（pageId 打标，供实体定位→锚点下钻）。
     * 重复调用按 pageId 幂等（先删旧块）。
     *
     * @return 本次入库块数
     */
    @Transactional(rollbackFor = Exception.class)
    public int indexSettingContent(Long bookId, Long pageId, String canonical) {
        if (pageId == null) {
            return 0;
        }
        deleteVectors(new FilterExpressionBuilder().eq("pageId", pageId).build());
        chunkMapper.delete(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getPageId, pageId));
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
    // 章节定稿回灌（CHAPTER，幂等：先删后插）
    // ------------------------------------------------------------------

    /**
     * 章节终稿入库：按 (bookId, chapterNum, CHAPTER) 幂等——删除旧块与旧向量后重建。
     *
     * @return 本次入库块数（0 = 空文本或章号不可得，跳过不报错）
     */
    /** 该章 CHAPTER 块是否存在（定稿消费者判断「上次回灌是否缺失」的廉价探针，走 book+chapter 索引） */
    public boolean hasChapterChunks(Long bookId, Integer chapterNum) {
        if (bookId == null || chapterNum == null) {
            return false;
        }
        return chunkMapper.selectCount(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId)
                .eq(NovelRagChunk::getChapterNum, chapterNum)
                .eq(NovelRagChunk::getChunkType, KIND_CHAPTER)) > 0;
    }

    /** 索引章节 */
    @Transactional(rollbackFor = Exception.class)
    public int indexChapter(Long bookId, Integer chapterNum, String content) {
        if (bookId == null || chapterNum == null || content == null || content.isBlank()) {
            return 0;
        }
        deleteChapter(bookId, chapterNum);
        return indexTyped(bookId, null, null, null, null, KIND_CHAPTER, chapterNum, content);
    }

    /**
     * 通用入库：切块 → 落 chunk 行 → 按契约打 metadata → 批量写向量。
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
            row.setSeq(chunk.seq());
            row.setContent(chunk.content());
            row.setTokenCount(chunk.tokenCount());
            row.setEmbeddingModel(embeddingModel);
            row.setStatus("READY");
            rows.add(row);
        }
        return index(rows);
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

    /** 本书块数（诊断/前端统计） */
    public long countChunks(Long bookId) {
        if (bookId == null) {
            return 0;
        }
        return chunkMapper.selectCount(new LambdaQueryWrapper<NovelRagChunk>()
                .eq(NovelRagChunk::getBookId, bookId));
    }

    // ------------------------------------------------------------------
    // 内部：写库 + 打标
    // ------------------------------------------------------------------

    /** 落 chunk 行（取回自增 id）→ 按契约打 metadata → 批量写向量 */
    private int index(List<NovelRagChunk> rows) {
        for (NovelRagChunk row : rows) {
            chunkMapper.insert(row);
        }
        List<Document> documents = new ArrayList<>(rows.size());
        for (NovelRagChunk row : rows) {
            documents.add(new Document(row.getContent(), buildMetadata(row)));
        }
        vectorStore.add(documents);
        log.info("RAG 入库: bookId={}, kind={}, chunks={}", rows.get(0).getBookId(),
                rows.get(0).getChunkType(), rows.size());
        return rows.size();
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

    /** 排序稳定输出（诊断用） */
    public Map<Long, List<NovelRagChunk>> groupByChapter(Long bookId) {
        Map<Long, List<NovelRagChunk>> result = new LinkedHashMap<>();
        chunkMapper.selectList(new LambdaQueryWrapper<NovelRagChunk>()
                        .eq(NovelRagChunk::getBookId, bookId)
                        .eq(NovelRagChunk::getChunkType, KIND_CHAPTER)
                        .orderByAsc(NovelRagChunk::getChapterNum))
                .forEach(chunk -> result.computeIfAbsent(
                        chunk.getChapterNum() == null ? -1L : chunk.getChapterNum().longValue(),
                        k -> new ArrayList<>()).add(chunk));
        return result;
    }
}
