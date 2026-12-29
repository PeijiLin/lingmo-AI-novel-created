package com.linpj.novel.create.module.book.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.CreateBookAddRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookPageRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterFinalizedMessage;
import com.linpj.novel.create.module.book.pojo.CreateBookVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookDraftGuard;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Service实现
* @createDate 2025-09-14 16:43:21
*/
@Service
public class CreateBookServiceImpl extends ServiceImpl<CreateBookMapper, CreateBook>
    implements CreateBookService{

    /** Redis模板 */
    private final RedisTemplate<String, Object> redisTemplate;

    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;

    /** 创建事件生产者 */
    private final CreationEventProducer creationEventProducer;

    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    /** 被活跃整书任务基线冻结引用的草稿修改守卫（可选注入；整书未启用时保持 null） */
    private BookDraftGuard bookDraftGuard;

    @Autowired(required = false)
    public void setBookDraftGuard(BookDraftGuard bookDraftGuard) {
        this.bookDraftGuard = bookDraftGuard;
    }

    public CreateBookServiceImpl(RedisTemplate<String, Object> redisTemplate, BookInfoService bookInfoService,
                                 CreationEventProducer creationEventProducer, BookChapterService bookChapterService) {
        this.redisTemplate = redisTemplate;
        this.bookInfoService = bookInfoService;
        this.creationEventProducer = creationEventProducer;
        this.bookChapterService = bookChapterService;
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
        // DEF-15：纯文本字段统一拒绝 <> 标记字符（与书名策略一致）
        com.linpj.novel.create.common.utils.PlainTextGuard.requireNoMarkup(title, "章节标题");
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
            // DEF-15：纯文本字段统一拒绝 <> 标记字符（与书名策略一致）
            com.linpj.novel.create.common.utils.PlainTextGuard.requireNoMarkup(createBook.getTitle(), "章节标题");
        }
        if (createBook.getSynopsis() != null) {
            ThrowsUtils.throwIf(createBook.getSynopsis().length() > 200, ErrorCode.PARAMS_ERROR, "章节简介不能超过200字");
            createBook.setNotes(createBook.getSynopsis());
        }
        createBook.setContent(sanitizeContent(createBook.getContent()));
        createBook.setWordCount(createBook.getContent() == null ? null
                : ChapterText.countWords(ChapterText.plainText(createBook.getContent())));
        createBook.setUpdatedTime(new java.util.Date());
        if (bookDraftGuard != null && createBook.getId() != null) {
            Long guardBookId = createBook.getBookId();
            if (guardBookId == null) {
                CreateBook persisted = this.getById(createBook.getId());
                guardBookId = persisted == null ? null : persisted.getBookId();
            }
            if (guardBookId != null) {
                String blocked = bookDraftGuard.blockReason(guardBookId, createBook.getId());
                ThrowsUtils.throwIf(blocked != null, ErrorCode.CONFLICT_ERROR, blocked);
            }
        }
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
            return com.linpj.novel.create.common.utils.DraftTextSanitizer.clean(text);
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

    /** 草稿是否已有发布侧绑定：发布时间回写过，或存在以本草稿为来源的发布章节。 */
    private boolean isPublished(CreateBook draft) {
        if (draft.getPublishedTime() != null) {
            return true;
        }
        return bookChapterService.getOne(new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getSourceDraftId, draft.getId()).last("LIMIT 1")) != null;
    }

    @Override
    @Transactional
    public void deleteChapter(CreateBook chapter) {
        ThrowsUtils.throwIf(chapter == null || chapter.getId() == null, ErrorCode.PARAMS_ERROR, "无效的章节ID");
        // 已发布草稿与发布侧 book_chapter 以章号 + sourceDraftId 绑定身份，直接删草稿会留下孤儿发布章，故先禁删
        ThrowsUtils.throwIf(isPublished(chapter), ErrorCode.CONFLICT_ERROR,
                "该章节已发布，不能直接删除；请先撤回发布后再删除");
        ThrowsUtils.throwIf(!this.removeById(chapter.getId()), ErrorCode.SYSTEM_ERROR, "删除章节失败");
    }

    @Override
    @Transactional
    public List<CreateBookVo> reorderChapters(Long bookId, List<Long> chapterIds) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ThrowsUtils.throwIf(chapterIds == null || chapterIds.isEmpty(), ErrorCode.PARAMS_ERROR, "请至少选择一章调整顺序");
        ThrowsUtils.throwIf(chapterIds.stream().anyMatch(id -> id == null || id <= 0),
                ErrorCode.PARAMS_ERROR, "章节ID必须为正整数");
        Set<Long> submitted = new HashSet<>(chapterIds);
        ThrowsUtils.throwIf(submitted.size() != chapterIds.size(), ErrorCode.PARAMS_ERROR, "章节列表存在重复章节");

        List<CreateBook> drafts = this.list(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId)
                .orderBy(true, true, CreateBook::getNumber));
        Set<Long> persistedIds = new HashSet<>();
        Map<Long, CreateBook> byId = new HashMap<>();
        for (CreateBook draft : drafts) {
            persistedIds.add(draft.getId());
            byId.put(draft.getId(), draft);
        }
        ThrowsUtils.throwIf(!submitted.equals(persistedIds), ErrorCode.PARAMS_ERROR,
                "章节列表不完整，请刷新章节目录后重试");

        // 已发布章节章号是发布侧身份键的一部分，固定不动；未发布章节依次占用剩余空闲章号，
        // 提交顺序决定它们之间的相对先后，但不能跨越已发布章节拖动
        Set<Integer> fixedNumbers = new HashSet<>();
        for (CreateBook draft : drafts) {
            if (draft.getNumber() != null && draft.getNumber() > 0 && isPublished(draft)) {
                fixedNumbers.add(draft.getNumber());
            }
        }
        Deque<Integer> freeNumbers = new ArrayDeque<>();
        for (int number = 1; number <= drafts.size(); number++) {
            if (!fixedNumbers.contains(number)) {
                freeNumbers.addLast(number);
            }
        }

        Map<Long, Integer> targetById = new HashMap<>();
        for (Long id : chapterIds) {
            CreateBook draft = byId.get(id);
            if (isPublished(draft)) {
                continue;
            }
            targetById.put(id, freeNumbers.pollFirst());
        }

        List<CreateBook> changed = new ArrayList<>();
        for (Long id : chapterIds) {
            CreateBook draft = byId.get(id);
            Integer target = targetById.get(id);
            if (target != null && !target.equals(draft.getNumber())) {
                changed.add(draft);
            }
        }
        if (!changed.isEmpty()) {
            // 两阶段改号：先落互不冲突的负号临时章号，再落最终章号，避免唯一索引在事务中途撞号
            java.util.Date now = new java.util.Date();
            int temp = 0;
            for (CreateBook draft : changed) {
                patchNumber(draft, --temp, now);
            }
            for (CreateBook draft : changed) {
                patchNumber(draft, targetById.get(draft.getId()), now);
                draft.setNumber(targetById.get(draft.getId()));
            }
        }

        return drafts.stream()
                .sorted((left, right) -> Integer.compare(
                        left.getNumber() == null ? 0 : left.getNumber(),
                        right.getNumber() == null ? 0 : right.getNumber()))
                .map(this::convertToVo)
                .toList();
    }

    /** 重排只改章号：patch 实体仅含 id/number/版本/更新时间，不触正文与结算事件。
     *  @Version 乐观锁下每次 updateById 成功后 DB 版本 +1，须同步递增内存实体，
     *  否则第二阶段改号仍用旧版本必然冲突（实测教训：单元打桩测不出，浏览器冒烟逮到）。 */
    private void patchNumber(CreateBook draft, int number, java.util.Date now) {
        CreateBook patch = new CreateBook();
        patch.setId(draft.getId());
        patch.setNumber(number);
        patch.setContentRevision(draft.getContentRevision());
        patch.setUpdatedTime(now);
        ThrowsUtils.throwIf(!this.updateById(patch), ErrorCode.CONFLICT_ERROR, "章节已被更新，请刷新后重试");
        if (draft.getContentRevision() != null) {
            draft.setContentRevision(draft.getContentRevision() + 1);
        }
    }

    /** 转换VO */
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




