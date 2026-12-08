package com.linpj.novel.create.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.CreateBookAddRequest;
import com.linpj.novel.create.pojo.dto.CreateBookPageRequest;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.ChapterFinalizedMessage;
import com.linpj.novel.create.pojo.vo.CreateBookVo;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.CreateBookService;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.producer.CreationEventProducer;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Service实现
* @createDate 2025-09-14 16:43:21
*/
@Service
public class CreateBookServiceImpl extends ServiceImpl<CreateBookMapper, CreateBook>
    implements CreateBookService{

    private final RedisTemplate<String, Object> redisTemplate;

    private final BookInfoService bookInfoService;

    private final CreationEventProducer creationEventProducer;

    public CreateBookServiceImpl(RedisTemplate<String, Object> redisTemplate, BookInfoService bookInfoService,
                                 CreationEventProducer creationEventProducer) {
        this.redisTemplate = redisTemplate;
        this.bookInfoService = bookInfoService;
        this.creationEventProducer = creationEventProducer;
    }

    /**
     * 根据图书id获取创作书籍列表
     * @param createBookPageRequest
     * @return
     */
    @Override
    public Page<CreateBookVo> createBookPageByBookId(CreateBookPageRequest createBookPageRequest) {
        Long bookId = createBookPageRequest.getBookId();
        Integer pageNum = createBookPageRequest.getPageNum();
        Integer pageSize = createBookPageRequest.getPageSize();
        // 创作台按 bookId 一次性拉取完整章节树（前端 pageSize=200）。
        // 该接口已鉴权且限定单本作品，不再套用公开列表页的反爬阈值（pageSize > 50），
        // 否则合法章节列表会返回 40001「爬虫异常」。仅保留硬上限防止异常大分页。
        ThrowsUtils.throwIf(pageNum == null || pageNum <= 0 || pageSize == null || pageSize <= 0 || pageSize > 1000,
                ErrorCode.PARAMS_ERROR, "分页参数非法");
        if (bookId == null || bookId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        Page<CreateBook> page = new Page<>(pageNum, pageSize);
        // 章节树按章号升序；publishedTime 对新章为 NULL，不能作为排序依据。
        LambdaQueryWrapper<CreateBook> wrapper = new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId)
                .orderBy(true, true, CreateBook::getNumber);
        Page<CreateBook> createBookPage = this.page(page, wrapper);
        Page<CreateBookVo> bookVoPage = new Page<>();
        bookVoPage.setCurrent(createBookPage.getCurrent());
        bookVoPage.setTotal(createBookPage.getTotal());
        bookVoPage.setSize(createBookPage.getSize());
        List<CreateBookVo> list = createBookPage.getRecords().stream().map(this::convertToVo).toList();
        bookVoPage.setRecords(list);
        return bookVoPage;
    }

    @Override
    @Transactional
    public CreateBookVo addCreateBook(CreateBookAddRequest createBookAddRequest) {
        // 参数校验
        if (createBookAddRequest.getBookId() == null || createBookAddRequest.getBookId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        BookInfo bookInfo = bookInfoService.getOne(new LambdaQueryWrapper<BookInfo>()
                .eq(BookInfo::getId, createBookAddRequest.getBookId()).last("FOR UPDATE"));
        if (bookInfo == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "书籍信息不存在");
        }

        Integer number = createBookAddRequest.getNumber();
        // 显式负章号直接拒绝（静默改号会让用户与落库章号不一致）；
        // null/0 是既有协议的"自动编号"占位（前端新建章节依赖），保持自动取下一个
        if (number != null && number < 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "章号必须为正整数");
        }
        if (number == null || number == 0) {
            number = nextChapterNumber(createBookAddRequest.getBookId());
        }
        String title = createBookAddRequest.getTitle();
        title = (title == null || title.trim().isEmpty()) ? "第" + number + "章" : title.trim();
        ThrowsUtils.throwIf(title.length() > 50, ErrorCode.PARAMS_ERROR, "章节标题不能超过50字");
        String synopsis = createBookAddRequest.getSynopsis() == null ? "" : createBookAddRequest.getSynopsis().trim();
        ThrowsUtils.throwIf(synopsis.length() > 200, ErrorCode.PARAMS_ERROR, "章节简介不能超过200字");

        Long authorId = createBookAddRequest.getAuthorId();
        if (authorId == null || authorId <= 0) {
            // 章节属于书，作者继承书作者（前端新增章节不传 authorId）
            authorId = bookInfo.getAuthorId();
        }
        if (authorId == null || authorId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "作者不存在");
        }
        CreateBook createBook = new CreateBook();

        BeanUtil.copyProperties(createBookAddRequest, createBook);
        createBook.setNumber(number);
        createBook.setContentRevision(1L);
        createBook.setTitle(title);
        createBook.setSynopsis(synopsis);
        createBook.setNotes(synopsis);
        createBook.setAuthorId(authorId);
        createBook.setContent(sanitizeContent(createBook.getContent()));
        createBook.setWordCount(ChapterText.countWords(ChapterText.plainText(createBook.getContent())));
        try {
            ThrowsUtils.throwIf(!this.save(createBook), ErrorCode.SYSTEM_ERROR);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "章号已被使用，请刷新章节列表后重试");
        }
        return convertToVo(createBook);
    }

    /** 章号缺省时取当前最大章号 +1，并发冲突由唯一索引拦截。 */
    private int nextChapterNumber(Long bookId) {
        CreateBook last = this.getOne(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId)
                .gt(CreateBook::getNumber, 0)
                .orderByDesc(CreateBook::getNumber)
                .last("LIMIT 1"));
        return last == null || last.getNumber() == null ? 1 : last.getNumber() + 1;
    }

    @Override
    public void updateCreateBook(CreateBook createBook) {
        if (createBook.getTitle() != null) {
            ThrowsUtils.throwIf(createBook.getTitle().isBlank(), ErrorCode.PARAMS_ERROR, "章节标题不能为空");
            ThrowsUtils.throwIf(createBook.getTitle().length() > 50, ErrorCode.PARAMS_ERROR, "章节标题不能超过50字");
        }
        if (createBook.getSynopsis() != null) {
            ThrowsUtils.throwIf(createBook.getSynopsis().length() > 200, ErrorCode.PARAMS_ERROR, "章节简介不能超过200字");
            createBook.setNotes(createBook.getSynopsis());
        }
        createBook.setContent(sanitizeContent(createBook.getContent()));
        createBook.setWordCount(createBook.getContent() == null ? null
                : ChapterText.countWords(ChapterText.plainText(createBook.getContent())));
        ThrowsUtils.throwIf(!this.updateById(createBook), ErrorCode.CONFLICT_ERROR,
                "章节已被更新，请保留当前编辑内容并重新打开章节");
        // 章节内容定稿 -> 发 Kafka 事件异步结算（阶段4：滚动摘要 + 人物状态抽取 + 内联伏笔补账）。
        // 消费者侧幂等（内容 hash 防重），发送失败不影响章节保存本身。
        if (createBook.getContent() != null) {
            try {
                ChapterFinalizedMessage event = new ChapterFinalizedMessage();
                event.setBookId(createBook.getBookId());
                event.setChapterId(createBook.getId());
                event.setTitle(createBook.getTitle());
                // content 非 String（JSONB 反序列化为 Map/List 等）时序列化为 JSON 文本，
                // 避免 String.valueOf 产生对象 toString 噪声进定稿事件
                event.setContent(createBook.getContent() instanceof String s
                        ? s : JsonUtil.toJson(createBook.getContent()));
                creationEventProducer.sendChapterFinalized(event);
            } catch (Exception e) {
                // 定稿结算失败不影响章节保存（下次保存会重发）
                org.slf4j.LoggerFactory.getLogger(CreateBookServiceImpl.class)
                        .error("章节定稿事件发送失败: chapterId={}", createBook.getId(), e);
            }
        }
    }

    /** 兜底清洗 Tiptap JSON 的文本节点，历史草稿里的内部标记不再写回、不再进定稿事件。 */
    private static Object sanitizeContent(Object content) {
        if (content instanceof String text) {
            return com.linpj.novel.create.utils.DraftTextSanitizer.clean(text);
        }
        if (content instanceof java.util.Map<?, ?> map) {
            java.util.Map<String, Object> copy = new java.util.LinkedHashMap<>();
            map.forEach((key, value) -> copy.put(String.valueOf(key), sanitizeContent(value)));
            return copy;
        }
        if (content instanceof java.util.List<?> list) {
            return list.stream().map(CreateBookServiceImpl::sanitizeContent).toList();
        }
        return content;
    }

    public CreateBookVo convertToVo(CreateBook createBook) {
        CreateBookVo createBookVo = new CreateBookVo();
        createBookVo.setId(createBook.getId());
        createBookVo.setBookId(createBook.getBookId());
        createBookVo.setTitle(createBook.getTitle());
        createBookVo.setNumber(createBook.getNumber());
        createBookVo.setWordCount(createBook.getWordCount());
        createBookVo.setContentRevision(createBook.getContentRevision());
        createBookVo.setStatus(createBook.getStatus());
        // JSONB 回读可能是 Map/List/PGobject，不能强转 String；统一序列化为 JSON 文本供稿纸解析。
        Object content = sanitizeContent(createBook.getContent());
        createBookVo.setContent(content == null ? null
                : (content instanceof String s ? s : JsonUtil.toJson(content)));
        createBookVo.setAuthorId(createBook.getAuthorId());
        if (createBook.getTags() != null && !"{}".equals(createBook.getTags())) {
            createBookVo.setTags(JsonUtil.fromJson(createBook.getTags(), new TypeToken<List<String>>(){}.getType()));
        }
        createBookVo.setNotes(createBook.getNotes());
        createBookVo.setSynopsis(createBook.getNotes());
        createBookVo.setPublishedTime(createBook.getPublishedTime());
        createBookVo.setUpdatedTime(createBook.getUpdatedTime());
        return createBookVo;
    }
}




