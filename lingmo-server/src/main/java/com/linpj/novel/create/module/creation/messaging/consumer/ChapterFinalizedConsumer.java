package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterFinalizedMessage;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ChapterFinalizeService;
import com.linpj.novel.create.module.worldstate.service.WikiCuratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * 章节定稿消费者（novel.chapter.finalized，设计第七节）
 *
 * 幂等：finalizeChapter 的 hash 未变返回 false 时，RAG 回灌与 Wiki 策展一起跳过——
 * 改名/改简介/重复保存只写业务表，不再重复 embedding 与追加设定。
 *
 * @author HL
 */
@Component
public class ChapterFinalizedConsumer {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(ChapterFinalizedConsumer.class);

    /** 章节定稿服务 */
    private final ChapterFinalizeService chapterFinalizeService;
    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;
    /** 创建书籍服务 */
    private final CreateBookService createBookService;
    /** Wiki整理器服务 */
    private final WikiCuratorService wikiCuratorService;

    public ChapterFinalizedConsumer(ChapterFinalizeService chapterFinalizeService,
                                     EmbeddingIndexService embeddingIndexService,
                                     CreateBookService createBookService) {
        this(chapterFinalizeService, embeddingIndexService, createBookService, null);
    }

    @Autowired
    public ChapterFinalizedConsumer(ChapterFinalizeService chapterFinalizeService,
                                     EmbeddingIndexService embeddingIndexService,
                                     CreateBookService createBookService,
                                     WikiCuratorService wikiCuratorService) {
        this.chapterFinalizeService = chapterFinalizeService;
        this.embeddingIndexService = embeddingIndexService;
        this.createBookService = createBookService;
        this.wikiCuratorService = wikiCuratorService;
    }

    /**
     * 确认语义：坏 JSON/缺字段是确定性毒消息，停泊确认不阻塞批次；其余失败（结算、回灌、策展）
     * 都是瞬时故障形态——整批 nack 延迟重投。重投幂等：定稿 hash 防重、回灌删后插、策展追加防重。
     * 注意：回灌/策展失败发生在 markProcessed 之后时，重投会走「重复定稿」分支——回灌靠
     * hasChapterChunks 缺失检查补回（见下），策展无廉价缺失判据、只能靠下次内容变更的保存重发。
     */
    @KafkaListener(topics = {CreationTopics.CHAPTER_FINALIZED}, groupId = "novel-chapter", concurrency = "3")
    public void onChapterFinalized(List<String> messages, Acknowledgment ack) {
        boolean transientFailure = false;
        for (String message : messages) {
            ChapterFinalizedMessage event;
            try {
                event = JsonUtil.fromJson(message, ChapterFinalizedMessage.class);
            } catch (Exception e) {
                log.error("章节定稿事件不可解析，停泊跳过（不重投）: {}", message, e);
                continue;
            }
            if (event == null || event.getBookId() == null || event.getContent() == null) {
                continue;
            }
            try {
                boolean processed = chapterFinalizeService.finalizeChapter(
                        event.getBookId(), event.getChapterId(), event.getTitle(), event.getContent());
                Integer chapterNum = resolveChapterNum(event.getChapterId());
                if (!processed) {
                    // hash 未变（含重投）：回灌缺失才补（廉价探针），避免每次重复保存都重烧 embedding；策展维持短路
                    if (chapterNum != null && !embeddingIndexService.hasChapterChunks(event.getBookId(), chapterNum)) {
                        backfillChapterChunks(event, chapterNum);
                    }
                    continue;
                }
                backfillChapterChunks(event, chapterNum);
                curateWiki(event, chapterNum);
            } catch (Exception e) {
                transientFailure = true;
                log.error("章节定稿事件消费失败（整批将 nack 重投）: {}", message, e);
            }
        }
        if (transientFailure) {
            ack.nack(0, Duration.ofSeconds(15));
        } else {
            ack.acknowledge();
        }
    }

    /** M2：终稿切块回灌（失败向上抛触发整批重投；indexChapter 先删后插，重投幂等） */
    private void backfillChapterChunks(ChapterFinalizedMessage event, Integer chapterNum) {
        if (chapterNum == null) {
            log.warn("章节 RAG 回灌跳过（章号不可得）: bookId={}, chapterId={}",
                    event.getBookId(), event.getChapterId());
            return;
        }
        int chunks = embeddingIndexService.indexChapter(
                event.getBookId(), chapterNum, event.getContent());
        log.info("章节 RAG 回灌: bookId={}, chapterNum={}, chunks={}",
                event.getBookId(), chapterNum, chunks);
    }

    /** S4：定稿后自动策展 Wiki（整体失败由服务层向上抛触发重投；单页失败仍在服务层隔离） */
    private void curateWiki(ChapterFinalizedMessage event, Integer chapterNum) {
        if (wikiCuratorService == null || chapterNum == null) {
            return;
        }
        int pages = wikiCuratorService.curate(event.getBookId(), event.getChapterId(), chapterNum,
                event.getTitle(), event.getContent());
        if (pages > 0) {
            log.info("定稿策展完成: bookId={}, chapterNum={}, pages={}",
                    event.getBookId(), chapterNum, pages);
        }
    }

    /** 章号解析：定稿事件的 chapterId 是 create_book 草稿 id，章号取其 number 字段 */
    private Integer resolveChapterNum(Long chapterId) {
        if (chapterId == null) {
            return null;
        }
        try {
            CreateBook draft = createBookService.getById(chapterId);
            return draft == null ? null : draft.getNumber();
        } catch (Exception e) {
            return null;
        }
    }
}
