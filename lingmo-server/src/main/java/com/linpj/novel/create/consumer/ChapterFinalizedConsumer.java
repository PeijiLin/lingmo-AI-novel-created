package com.linpj.novel.create.consumer;

import com.linpj.novel.create.constant.CreationTopics;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.ChapterFinalizedMessage;
import com.linpj.novel.create.service.CreateBookService;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.utils.JsonUtil;
import com.linpj.novel.create.worldstate.ChapterFinalizeService;
import com.linpj.novel.create.worldstate.WikiCuratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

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

    private static final Logger log = LoggerFactory.getLogger(ChapterFinalizedConsumer.class);

    private final ChapterFinalizeService chapterFinalizeService;
    private final EmbeddingIndexService embeddingIndexService;
    private final CreateBookService createBookService;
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

    @KafkaListener(topics = {CreationTopics.CHAPTER_FINALIZED}, groupId = "novel-chapter", concurrency = "3")
    public void onChapterFinalized(List<String> messages, Acknowledgment ack) {
        for (String message : messages) {
            try {
                ChapterFinalizedMessage event = JsonUtil.fromJson(message, ChapterFinalizedMessage.class);
                if (event == null || event.getBookId() == null || event.getContent() == null) {
                    continue;
                }
                boolean processed = chapterFinalizeService.finalizeChapter(
                        event.getBookId(), event.getChapterId(), event.getTitle(), event.getContent());
                if (!processed) {
                    // hash 未变/结算异常：RAG 回灌与策展一起跳过，避免重复烧 embedding 与重复追加
                    continue;
                }
                Integer chapterNum = resolveChapterNum(event.getChapterId());
                backfillChapterChunks(event, chapterNum);
                curateWiki(event, chapterNum);
            } catch (Exception e) {
                log.error("章节定稿事件消费失败: {}", message, e);
            }
        }
        ack.acknowledge();
    }

    /** M2：终稿切块回灌（失败不阻塞账本主流程——RAG 是投影，缺章可重发补） */
    private void backfillChapterChunks(ChapterFinalizedMessage event, Integer chapterNum) {
        try {
            if (chapterNum == null) {
                log.warn("章节 RAG 回灌跳过（章号不可得）: bookId={}, chapterId={}",
                        event.getBookId(), event.getChapterId());
                return;
            }
            int chunks = embeddingIndexService.indexChapter(
                    event.getBookId(), chapterNum, event.getContent());
            log.info("章节 RAG 回灌: bookId={}, chapterNum={}, chunks={}",
                    event.getBookId(), chapterNum, chunks);
        } catch (Exception e) {
            log.error("章节 RAG 回灌失败: bookId={}, chapterId={}",
                    event.getBookId(), event.getChapterId(), e);
        }
    }

    /** S4：定稿后自动策展 Wiki（单页失败由服务层隔离，这里再兜一层不影响 RAG/定稿） */
    private void curateWiki(ChapterFinalizedMessage event, Integer chapterNum) {
        if (wikiCuratorService == null || chapterNum == null) {
            return;
        }
        try {
            int pages = wikiCuratorService.curate(event.getBookId(), event.getChapterId(), chapterNum,
                    event.getTitle(), event.getContent());
            if (pages > 0) {
                log.info("定稿策展完成: bookId={}, chapterNum={}, pages={}",
                        event.getBookId(), chapterNum, pages);
            }
        } catch (Exception e) {
            log.error("定稿策展失败（不影响章节保存）: bookId={}, chapterNum={}",
                    event.getBookId(), chapterNum, e);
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
