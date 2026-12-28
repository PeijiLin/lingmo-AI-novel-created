package com.linpj.novel.create.module.kb.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.kb.mapper.KnowledgeBaseMapper;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBaseDto;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBasePageRequest;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBase;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.kb.pojo.KnowledgeBaseVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @author HL
 */
@Service
public class KnowledgeBaseServiceImpl extends ServiceImpl<KnowledgeBaseMapper, KnowledgeBase>
        implements KnowledgeBaseService {
    /** 日志器 */
    private static final Logger logger = LoggerFactory.getLogger(KnowledgeBaseServiceImpl.class);

    /** KB来源服务 */
    private final KbSourceService kbSourceService;
    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public KnowledgeBaseServiceImpl(KbSourceService kbSourceService,
                                     EmbeddingIndexService embeddingIndexService,
                                     BookOwnershipService ownership) {
        this.kbSourceService = kbSourceService;
        this.embeddingIndexService = embeddingIndexService;
        this.ownership = ownership;
    }

//    /**
//     * 使用的索引名称，用于标识 DashScope 中的向量存储空间。
//     */
//    @Value("${novel.rag.index-name}")
//    private String indexName;
//
//    /**
//     * Spring AI 快速入门 PDF 资源文件路径。
//     */
//    @Value("classpath:/data/spring_ai_alibaba_quickstart.pdf")
//    private Resource springAiResource;
//
//
//    /**
//     * DashScope API 实例，用于调用 DashScope 提供的各种能力。
//     */
//    private final DashScopeApi dashscopeApi;
//
//    public KnowledgeBaseServiceImpl(DashScopeApi dashscopeApi) {
//        this.dashscopeApi = dashscopeApi;
//    }


//    /**
//     * 导入并处理文档资源，将其切分后存入 DashScope 云端向量存储中。
//     * 包括以下步骤：
//     * 1. 将资源文件保存为临时文件；
//     * 2. 读取并切分文档；
//     * 3. 存储到 DashScope 云向量库。
//     */
//    @Override
//    public void importDocuments() {
//        String path = saveToTempFile(springAiResource);
//
//        // 1. 导入并切分文档
//        DocumentReader reader = new DashScopeDocumentCloudReader(path, dashscopeApi, null);
//        List<Document> documentList = reader.get();
//        logger.info("{} documents loaded and split", documentList.size());
//
//        // 2. 将文档添加到 DashScope 云端向量存储
//        VectorStore vectorStore = new DashScopeCloudStore(dashscopeApi, new DashScopeStoreOptions(indexName));
//        vectorStore.add(documentList);
//        logger.info("{} documents added to dashscope cloud vector store", documentList.size());
//    }
//
//    /**
//     * 将给定的资源文件保存为临时文件，并返回其绝对路径。
//     *
//     * @param springAiResource 要保存的资源文件
//     * @return 临时文件的绝对路径
//     */
//    private String saveToTempFile(Resource springAiResource) {
//        try {
//            File tempFile = File.createTempFile("spring_ai_alibaba_quickstart", ".pdf");
//            tempFile.deleteOnExit();
//
//            try (InputStream inputStream = springAiResource.getInputStream();
//                 FileOutputStream outputStream = new FileOutputStream(tempFile)) {
//                byte[] buffer = new byte[4096];
//                int bytesRead;
//                while ((bytesRead = inputStream.read(buffer)) != -1) {
//                    outputStream.write(buffer, 0, bytesRead);
//                }
//            }
//
//            return tempFile.getAbsolutePath();
//        }
//        catch (IOException e) {
//            throw new RuntimeException(e);
//        }
//    }


//    /**
//     * 文件上传接口
//     * @param file 上传文件
//     */
//    @Override
//    public void uploadDocument(MultipartFile file) {
//        try {
//            // 创建临时文件
//            File tempFile = File.createTempFile("upload_", "_" + file.getOriginalFilename());
//            List<Document> documentList = getDocuments(file, tempFile);
//            logger.info("{} documents loaded and split from uploaded file", documentList.size());
//
//            // 将文档添加到 DashScope 云端向量存储
//            VectorStore vectorStore = new DashScopeCloudStore(dashscopeApi, new DashScopeStoreOptions(indexName));
//            vectorStore.add(documentList);
//            logger.info("{} documents added to dashscope cloud vector store from uploaded file", documentList.size());
//
//        } catch (IOException e) {
//            logger.error("Failed to upload and process document", e);
//            throw new RuntimeException("Failed to upload and process document", e);
//        }
//    }

    @Override
    public Long addKnowledgeBase(KnowledgeBaseDto knowledgeBaseDto) {
        if (StringUtils.isBlank(knowledgeBaseDto.getName())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        if (knowledgeBaseDto.getDescription() != null && knowledgeBaseDto.getDescription().length() > 500) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "知识库描述不能超过 500 字");
        }
        if (UserStatusContext.getCurrentUserId() == null) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        // 关联书籍时必须校验归属（幽灵书/他人书直接拒绝，杜绝孤儿知识库）；
        // userId 一律取登录态、忽略客户端传参（原 equals 判断会误拒自带 userId 的合法请求）
        if (knowledgeBaseDto.getBookId() != null) {
            ownership.requireOwnedBook(knowledgeBaseDto.getBookId());
        }
        knowledgeBaseDto.setUserId(UserStatusContext.getCurrentUserId());
        KnowledgeBase knowledgeBase = BeanUtil.copyProperties(knowledgeBaseDto, KnowledgeBase.class);
        boolean save = this.save(knowledgeBase);
        ThrowsUtils.throwIf(!save, ErrorCode.SYSTEM_ERROR);
        return knowledgeBase.getId();
    }

    @Override
    public Page<KnowledgeBaseVo> pageKnowledgeBase(KnowledgeBasePageRequest pageRequest) {
        Long currentUserId = UserStatusContext.getCurrentUserId();
        if (currentUserId == null) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        // 分页归一（同章节分页口径）：负 pageSize 拒绝防 MP 不限量全量、null 缺省、超大钳制 100
        long pageNum = pageRequest.getPageNum() == null ? 1L : pageRequest.getPageNum().longValue();
        long pageSize = pageRequest.getPageSize() == null ? 10L : pageRequest.getPageSize().longValue();
        ThrowsUtils.throwIf(pageSize < 1, ErrorCode.PARAMS_ERROR, "pageSize 须为正整数");
        pageRequest.setPageNum((int) Math.min(Math.max(1, pageNum), Integer.MAX_VALUE));
        pageRequest.setPageSize((int) Math.min(pageSize, 100));
        LambdaQueryWrapper<KnowledgeBase> wrapper = new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getUserId, currentUserId);
        // 支持按 bookId 过滤（前端知识库详情按书取库）
        if (pageRequest.getBookId() != null && pageRequest.getBookId() > 0) {
            wrapper.eq(KnowledgeBase::getBookId, pageRequest.getBookId());
        }
        Page<KnowledgeBase> knowledgeBasePage = new Page<>(pageRequest.getPageNum(), pageRequest.getPageSize());
        knowledgeBasePage = this.page(knowledgeBasePage, wrapper);
        if (knowledgeBasePage.getRecords() == null || knowledgeBasePage.getRecords().isEmpty()) {
            return new Page<>();
        }
        List<KnowledgeBaseVo> knowledgeBaseVos = BeanUtil.copyToList(knowledgeBasePage.getRecords(), KnowledgeBaseVo.class);
        Page<KnowledgeBaseVo> knowledgeBaseVoPage = new Page<>();
        knowledgeBaseVoPage.setRecords(knowledgeBaseVos);
        knowledgeBaseVoPage.setTotal(knowledgeBasePage.getTotal());
        knowledgeBaseVoPage.setSize(knowledgeBasePage.getSize());
        knowledgeBaseVoPage.setCurrent(knowledgeBasePage.getCurrent());
        return knowledgeBaseVoPage;
    }

//    private List<Document> getDocuments(MultipartFile file, File tempFile) throws IOException {
//        tempFile.deleteOnExit();
//
//        // 将上传的文件内容写入临时文件
//        try (InputStream inputStream = file.getInputStream();
//             FileOutputStream outputStream = new FileOutputStream(tempFile)) {
//            byte[] buffer = new byte[4096];
//            int bytesRead;
//            while ((bytesRead = inputStream.read(buffer)) != -1) {
//                outputStream.write(buffer, 0, bytesRead);
//            }
//        }
//
//        // 使用 DashScopeDocumentCloudReader 读取并切分文档
//        DocumentReader reader = new DashScopeDocumentCloudReader(tempFile.getAbsolutePath(), dashscopeApi, null);
//        List<Document> documentList = reader.get();
//        return documentList;
//    }

    @Override
    public List<NovelKbSource> listSources(Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        ownership.requireOwnedBook(bookId);
        return kbSourceService.listByBook(bookId);
    }

    @Override
    public void removeSource(Long sourceId) {
        ThrowsUtils.throwIf(sourceId == null || sourceId <= 0, ErrorCode.PARAMS_ERROR, "无效的素材ID");
        NovelKbSource source = kbSourceService.getById(sourceId);
        ownership.requireOwnedBook(source.getBookId());
        kbSourceService.deleteSource(sourceId);
    }

    @Override
    public void removeKnowledgeBaseCascade(Long knowledgeBaseId) {
        ThrowsUtils.throwIf(knowledgeBaseId == null || knowledgeBaseId <= 0,
                ErrorCode.PARAMS_ERROR, "无效的知识库ID");
        Long currentUserId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(currentUserId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        KnowledgeBase knowledgeBase = this.getById(knowledgeBaseId);
        ThrowsUtils.throwIf(knowledgeBase == null, ErrorCode.NOT_FOUND_ERROR, "知识库不存在");
        ThrowsUtils.throwIf(!currentUserId.equals(knowledgeBase.getUserId()),
                ErrorCode.FORBIDDEN_ERROR, "无权删除该知识库");
        // 素材、块与向量以 bookId 为主域：知识库删除时同步清书，避免残留孤儿向量
        for (NovelKbSource source : kbSourceService.listByBook(knowledgeBase.getBookId())) {
            kbSourceService.deleteSource(source.getId());
        }
        embeddingIndexService.deleteBook(knowledgeBase.getBookId());
        boolean removed = this.removeById(knowledgeBaseId);
        ThrowsUtils.throwIf(!removed, ErrorCode.SYSTEM_ERROR);
    }

}
