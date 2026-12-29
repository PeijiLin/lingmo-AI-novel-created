package com.linpj.novel.create.module.kb.messaging;

import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBase;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import com.linpj.novel.create.common.utils.FileUtil;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentReader;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 知识库文档上传消费者（document-upload）
 *
 * M2 重设计：走 ingest 统一入口（novel_kb_source + novel_rag_chunk + 向量投影），
 * 不再直写 vector_store / knowledge_base.document_ids。
 *
 * 批量消费 + 手动确认模式（与 application.yml 的 listener.type: batch 对齐）。
 * 确认语义：缺字段/知识库不存在/正文为空是确定性问题，停泊确认不重投；
 * 下载与入库的瞬时失败整批 nack 延迟重投（重投幂等：同名源 upsert 重置 PARSING、先删旧块再入）。
 * 入库中途失败先把来源标 FAILED，禁止永久停留在 PARSING。
 *
 * @author HL
 */
@Component
public class EventConsumer {

    /** 文件工具类 */
    private final FileUtil fileUtil;

    /** 日志器 */
    private static final Logger logger = LoggerFactory.getLogger(EventConsumer.class);

    /** 抽取文本上限（与同步上传 CustomizeKnowledgeBaseServiceImpl 同口径，切块/向量化全量物化须先截流） */
    static final int MAX_EXTRACTED_TEXT_CHARS = 2_000_000;

    /** 知识基础服务 */
    private final KnowledgeBaseService knowledgeBaseService;

    /** KB来源服务 */
    private final KbSourceService kbSourceService;

    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;

    public EventConsumer(FileUtil fileUtil, KnowledgeBaseService knowledgeBaseService,
                         KbSourceService kbSourceService, EmbeddingIndexService embeddingIndexService) {
        this.fileUtil = fileUtil;
        this.knowledgeBaseService = knowledgeBaseService;
        this.kbSourceService = kbSourceService;
        this.embeddingIndexService = embeddingIndexService;
    }

    /**
     * 批量消费签名（List 签名是 batch 容器的硬性要求，单条签名会在运行时抛异常）
     */
    @KafkaListener(topics = {"document-upload"}, groupId = "adminGroup", concurrency = "5")
    public void onEvent(List<String> events, Acknowledgment ack) {
        boolean transientFailure = false;
        for (String event : events) {
            try {
                processEvent(event);
            } catch (Exception e) {
                // 确定性停泊走 processEvent 内部 return；抛到这里的都是瞬时故障形态，整批 nack 重投
                transientFailure = true;
                logger.error("文档上传事件处理失败（整批将 nack 重投）: {}", event, e);
            }
        }
        if (transientFailure) {
            ack.nack(0, java.time.Duration.ofSeconds(15));
        } else {
            ack.acknowledge();
        }
    }

    /** 处理事件 */
    private void processEvent(String event) {
        Type type = new TypeToken<Map<String, Object>>() {
        }.getType();
        Map<String, Object> map = JsonUtil.fromJson(event, type);
        // 生产者写入的字段是 file（MinIO URL 字符串）与 knowledgeBaseId（数字）
        Object fileUrlObj = map.get("file");
        Object knowledgeIdObj = map.get("knowledgeBaseId");
        if (!(fileUrlObj instanceof String fileUrl) || !(knowledgeIdObj instanceof Number knowledgeId)) {
            logger.warn("文档上传事件缺少 file/knowledgeBaseId 字段或类型不符，跳过: {}", event);
            return;
        }
        long knowledgeBaseId = knowledgeId.longValue();
        KnowledgeBase knowledgeBase = knowledgeBaseService.getById(knowledgeBaseId);
        if (knowledgeBase == null) {
            logger.warn("文档上传事件引用的知识库不存在，跳过: knowledgeBaseId={}", knowledgeBaseId);
            return;
        }

        Map<String, String> params = fileUtil.generateParams(fileUrl);
        String objectName = params.get("objectName");

        // 解析文件
        File tempFile = null;
        NovelKbSource source = null;
        try {
            tempFile = File.createTempFile("upload_", "_" + objectName);
            String content;
            try (InputStream inputStream = fileUtil.downloadByUrlAsStream(fileUrl)) {
                content = extractText(inputStream, tempFile);
            }
            if (content == null || content.isBlank()) {
                logger.warn("文档内容为空或解析失败: file={}", fileUrl);
                return;
            }
            if (content.length() > MAX_EXTRACTED_TEXT_CHARS) {
                // 确定性超限：停泊确认不重投（与同步上传同一上限口径）；源行尚未建立，不留 PARSING 残行
                logger.warn("文档抽取文本超限停泊（上限 {} 字，实际 {} 字）: file={}",
                        MAX_EXTRACTED_TEXT_CHARS, content.length(), fileUrl);
                return;
            }
            source = kbSourceService.upsertUpload(
                    knowledgeBase.getBookId(), knowledgeBase.getUserId(), objectName, fileUrl);
            int chunks = embeddingIndexService.indexSourceContent(
                    knowledgeBase.getBookId(), source.getId(), content);
            kbSourceService.markReady(source, chunks);
            logger.info("文档素材入库: bookId={}, sourceId={}, file={}, chunks={}",
                    knowledgeBase.getBookId(), source.getId(), objectName, chunks);
        } catch (IOException e) {
            markFailedQuietly(source);
            throw new RuntimeException(e);
        } catch (RuntimeException e) {
            markFailedQuietly(source);
            throw e;
        } finally {
            if (tempFile != null) {
                try {
                    java.nio.file.Files.deleteIfExists(tempFile.toPath());
                } catch (IOException ignored) {
                    logger.warn("临时文件清理失败: file={}", tempFile.getName());
                }
            }
        }
    }

    /** 入库中途失败：先落 FAILED 再向上抛（重投时 upsertUpload 会把同名源重置回 PARSING） */
    private void markFailedQuietly(NovelKbSource source) {
        if (source == null) {
            return;
        }
        try {
            kbSourceService.markFailed(source);
        } catch (Exception markError) {
            logger.warn("来源标 FAILED 失败: sourceId={}, error={}", source.getId(), markError.getMessage());
        }
    }

    /** 提取文本 */
    private String extractText(InputStream inputStream, File tempFile) throws IOException {
        try (FileOutputStream outputStream = new FileOutputStream(tempFile)) {
            byte[] buffer = new byte[4096];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
        }
        DocumentReader reader = new TikaDocumentReader("file:" + tempFile.getAbsolutePath());
        List<Document> documents = reader.get();
        return documents.stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n\n"));
    }
}
