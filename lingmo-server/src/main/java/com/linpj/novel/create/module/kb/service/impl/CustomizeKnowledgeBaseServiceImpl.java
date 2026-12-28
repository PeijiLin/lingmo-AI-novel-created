package com.linpj.novel.create.module.kb.service.impl;


import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBase;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.kb.service.CustomizeKnowledgeBaseService;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import com.linpj.novel.create.common.utils.AiKeyProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentReader;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 知识库素材入库（M2 重设计：chunk 权威记录 + 向量投影）
 *
 * <p>与旧实现的差异：切块/打标/写向量全部收敛到 ingest 包（ChunkingService + EmbeddingIndexService），
 * 素材文本持久化在 novel_kb_source + novel_rag_chunk，可随时重建向量。
 *
 * @author HL
 */
@Service
public class CustomizeKnowledgeBaseServiceImpl implements CustomizeKnowledgeBaseService {

    /** 日志器 */
    private static final Logger logger = LoggerFactory.getLogger(CustomizeKnowledgeBaseServiceImpl.class);

    /** 纯文本直投上限（域外粘贴的整本/超长文本按块付费，先在入参侧截流） */
    static final int MAX_TEXT_CONTENT_CHARS = 500_000;

    /** 文件抽取文本上限（同步与异步摄取共用口径：切块/向量化全量物化，超限明确拒绝） */
    static final int MAX_EXTRACTED_TEXT_CHARS = 2_000_000;

    /** 知识基础服务 */
    private final KnowledgeBaseService knowledgeBaseService;
    /** KB来源服务 */
    private final KbSourceService kbSourceService;
    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;
    /** 所有权 */
    private final BookOwnershipService ownership;

    /** 仅用于配置存在性探测（AiKeyProbe），永不回显 */
    @Value("${spring.ai.openai.embedding.api-key:}")
    private String embeddingApiKey;

    public CustomizeKnowledgeBaseServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                              KbSourceService kbSourceService,
                                              EmbeddingIndexService embeddingIndexService,
                                              BookOwnershipService ownership) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.kbSourceService = kbSourceService;
        this.embeddingIndexService = embeddingIndexService;
        this.ownership = ownership;
    }

    @Override
    public void uploadFile(MultipartFile file, Long knowledgeBaseId) {
        KnowledgeBase byId = knowledgeBaseService.getById(knowledgeBaseId);
        if (byId == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "知识库不存在");
        }
        ownership.requireOwnedBook(byId.getBookId());
        requireEmbeddingConfigured();
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容为空或无法解析");
        }
        String fileName = safeFileName(file.getOriginalFilename());
        // DEF-10：扩展名白名单 + 文件名危险段拒绝 + 内容魔数/嗅探三重校验（evil.html/双扩展/伪二进制拒于入库前）
        try (InputStream headIn = file.getInputStream()) {
            byte[] head = headIn.readNBytes(8192);
            com.linpj.novel.create.common.utils.KbUploadGuard.requireAcceptable(fileName, head);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "素材入库失败，请稍后重试");
        }
        File tempFile = null;
        try {
            tempFile = File.createTempFile("upload_", "_" + fileName);
            String content;
            try {
                content = extractText(file, tempFile);
            } catch (IOException e) {
                logger.warn("文件读取失败: file={}, err={}", fileName, e.getMessage());
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "素材入库失败，请稍后重试");
            } catch (RuntimeException e) {
                // Tika 解析异常（含空文件）统一业务化，不外泄内部类名/堆栈语义
                logger.warn("文件解析失败: file={}, err={}", fileName, e.getMessage());
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容为空或无法解析");
            }
            ingestUpload(byId, fileName, content);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "素材入库失败，请稍后重试");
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

    @Override
    public void uploadContent(String content, Long knowledgeBaseId) {
        KnowledgeBase byId = knowledgeBaseService.getById(knowledgeBaseId);
        if (byId == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "知识库不存在");
        }
        ownership.requireOwnedBook(byId.getBookId());
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "内容不能为空");
        }
        if (content.length() > MAX_TEXT_CONTENT_CHARS) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,
                    "文本内容过长（上限 " + MAX_TEXT_CONTENT_CHARS + " 字），请拆分后分次录入");
        }
        requireEmbeddingConfigured();
        NovelKbSource source = kbSourceService.createManual(byId.getBookId(), byId.getUserId(), content);
        int chunks;
        try {
            chunks = embeddingIndexService.indexSourceContent(byId.getBookId(), source.getId(), content);
        } catch (RuntimeException e) {
            // 入库事务已回滚且原文不落库（无从重试）：删孤儿来源行，避免 FAILED 永久堆积；用户重新录入即可
            kbSourceService.deleteSource(source.getId());
            logger.warn("文本素材入库失败（已清理来源行）: bookId={}, sourceId={}, err={}",
                    byId.getBookId(), source.getId(), e.getMessage());
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "素材入库失败，请稍后重试");
        }
        if (chunks == 0) {
            kbSourceService.deleteSource(source.getId());
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "素材内容为空或无法切分");
        }
        kbSourceService.markReady(source, chunks);
        logger.info("文本素材入库: bookId={}, sourceId={}, chunks={}",
                byId.getBookId(), source.getId(), chunks);
    }

    /** 文件素材：同名重传 = 替换（uk_kb_source_file 语义） */
    private void ingestUpload(KnowledgeBase kb, String fileName, String content) {
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容为空或无法解析");
        }
        if (content.length() > MAX_EXTRACTED_TEXT_CHARS) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,
                    "文件解析文本过长（上限 " + MAX_EXTRACTED_TEXT_CHARS + " 字），请拆分文件后重试");
        }
        NovelKbSource source = kbSourceService.upsertUpload(kb.getBookId(), kb.getUserId(), fileName, null);
        int chunks;
        try {
            chunks = embeddingIndexService.indexSourceContent(kb.getBookId(), source.getId(), content);
        } catch (RuntimeException e) {
            // 新来源失败删行（不留孤儿）；同名替换失败时旧内容完好，恢复 READY 不误伤好素材
            if (source.isNewlyCreated()) {
                kbSourceService.deleteSource(source.getId());
            } else {
                kbSourceService.restoreReady(source);
            }
            logger.warn("文件素材入库失败: bookId={}, sourceId={}, file={}, err={}",
                    kb.getBookId(), source.getId(), fileName, e.getMessage());
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "素材入库失败，请稍后重试");
        }
        if (chunks == 0) {
            if (source.isNewlyCreated()) {
                kbSourceService.deleteSource(source.getId());
            } else {
                kbSourceService.restoreReady(source);
            }
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容为空或无法切分");
        }
        kbSourceService.markReady(source, chunks);
        logger.info("文件素材入库: bookId={}, sourceId={}, file={}, chunks={}",
                kb.getBookId(), source.getId(), fileName, chunks);
    }

    /** 与 /knowledgeBase/capability 同口径：未配置时在建行之前拒绝，避免产生卡 PARSING 的孤儿来源 */
    private void requireEmbeddingConfigured() {
        if (!AiKeyProbe.isConfigured(embeddingApiKey)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "Embedding 服务未配置，暂不可入库");
        }
    }

    /** 只保留文件名本身：上传名可能含 ../ 或绝对路径，绝不能拼进本地临时文件路径。 */
    static String safeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "upload";
        }
        String normalized = original.replace('\\', '/');
        String base = normalized.substring(normalized.lastIndexOf('/') + 1).trim()
                .replaceAll("\\p{Cntrl}", "");
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            return "upload";
        }
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    /** 提取文本 */
    private String extractText(MultipartFile file, File tempFile) throws IOException {
        tempFile.deleteOnExit();
        try (InputStream inputStream = file.getInputStream();
             FileOutputStream outputStream = new FileOutputStream(tempFile)) {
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
