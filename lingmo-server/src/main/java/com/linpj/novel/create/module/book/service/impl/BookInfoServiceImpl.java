package com.linpj.novel.create.module.book.service.impl;
import java.time.Duration;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.constant.CacheConsts;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookVisitDailyMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.book.pojo.BookCreateRequest;
import com.linpj.novel.create.module.book.pojo.BookInfoUpdateRequest;
import com.linpj.novel.create.module.book.pojo.BookPageRequest;
import com.linpj.novel.create.module.book.pojo.BookPublishRequest;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.book.pojo.BookCategory;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookContent;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.BookVisitDaily;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookCategoryService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookContentService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.CommonHandle;
import com.linpj.novel.create.common.utils.FileUtil;
import com.linpj.novel.create.common.utils.JsonUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
* @author HL
* @description 针对表【book_info(小说信息)】的数据库操作Service实现
* @createDate 2025-09-09 16:27:08
*/
@Slf4j
@Service
public class BookInfoServiceImpl extends ServiceImpl<BookInfoMapper, BookInfo>
    implements BookInfoService {

    /** Redis模板 */
    private final RedisTemplate<String, Object> redisTemplate;

    /** 作者信息服务 */
    private final AuthorInfoService authorInfoService;

    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    /** 书籍内容服务 */
    private final BookContentService bookContentService;

    /** 创建书籍映射器 */
    @Resource
    private CreateBookMapper createBookMapper;

    /** T9 按日阅读统计（字段注入独立于构造器，存量单测构造不受影响） */
    @Resource
    private BookVisitDailyMapper bookVisitDailyMapper;

    /** T11 粉丝计数（字段注入；未注入时公开主页粉丝数按 0 容错） */
    @Resource
    private com.linpj.novel.create.module.user.mapper.AuthorFollowMapper authorFollowMapper;

    /** 文件工具类 */
    @Resource
    private FileUtil fileUtil;

    /** 书籍分类服务 */
    @Resource
    private BookCategoryService bookCategoryService;

    /** B1 封面上限：2MB */
    private static final long MAX_COVER_BYTES = 2L * 1024 * 1024;
    /** COVEREXTENSIONS集合 */
    private static final java.util.Set<String> COVER_EXTENSIONS = java.util.Set.of("jpg", "jpeg", "png", "webp");
    /** COVERCONTENTTYPES集合 */
    private static final java.util.Set<String> COVER_CONTENT_TYPES =
            java.util.Set.of("image/jpeg", "image/png", "image/webp");

    public BookInfoServiceImpl(RedisTemplate<String, Object> redisTemplate,
                               AuthorInfoService authorInfoService,
                               BookChapterService bookChapterService,
                               BookContentService bookContentService) {
        this.redisTemplate = redisTemplate;
        this.authorInfoService = authorInfoService;
        this.bookChapterService = bookChapterService;
        this.bookContentService = bookContentService;
    }


    @Override
    public Page<BookInfoListVo> pageBookList(BookPageRequest bookPageRequest) {
        // 分页参数归一：pageNum<1 钳到第一页；pageSize<1 直接拒绝（负数会被 MyBatis-Plus 当不限量而全量返回）
        long pageNumRaw = bookPageRequest.getPageNum() == null ? 1L : bookPageRequest.getPageNum().longValue();
        long pageSizeRaw = bookPageRequest.getPageSize() == null ? 10L : bookPageRequest.getPageSize().longValue();
        ThrowsUtils.throwIf(pageSizeRaw < 1, ErrorCode.PARAMS_ERROR, "pageSize 须为正整数");
        bookPageRequest.setPageNum((int) Math.min(Math.max(1, pageNumRaw), Integer.MAX_VALUE));
        bookPageRequest.setPageSize((int) Math.min(pageSizeRaw, Integer.MAX_VALUE));
        ThrowsUtils.throwIf(CommonHandle.isReptile(bookPageRequest.getPageSize()), ErrorCode.REPTILE_ERROR);
        // 终审 Minor：排序先归一并回写，再建缓存键（键与查询同口径，非法值不碎片化缓存）
        bookPageRequest.setSortMode(normalizeSort(bookPageRequest.getSortMode()));
        String cacheKey = buildCacheKey(bookPageRequest);

        // 尝试从缓存获取
        Page<BookInfoListVo> cachedPage = (Page<BookInfoListVo>) redisTemplate.opsForValue().get(cacheKey);
        if (cachedPage != null) {
            return cachedPage;
        }
        // 创建分页对象
        Page<BookInfo> page = new Page<>(bookPageRequest.getPageNum(), bookPageRequest.getPageSize());

        // 创建查询条件（T8：排序归一后回写请求对象，供缓存键与查询共用同一口径）
        String sort = normalizeSort(bookPageRequest.getSortMode());
        bookPageRequest.setSortMode(sort);
        LambdaQueryWrapper<BookInfo> wrapper = new LambdaQueryWrapper<>();
        excludeTestBooks(wrapper);
        // 不再按 bookStatus 过滤：已完结（1）书目与连载中（0）一同在发现页陈列
        applyBookSort(wrapper, sort);
        if (bookPageRequest.getCategoryId() != null) {
            wrapper.eq(BookInfo::getCategoryId, bookPageRequest.getCategoryId());
        }

        if (bookPageRequest.getWorkDirection() != null) {
            wrapper.eq(BookInfo::getWorkDirection, bookPageRequest.getWorkDirection());
        }
        if (StringUtils.isNotBlank(bookPageRequest.getTag())) {
            // B5 标签筛选：tags 为 JSON 文本数组，按带引号的标签精确匹配；通配符须转义（同 BUG-15 范式）
            String escaped = bookPageRequest.getTag().trim()
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            wrapper.apply("tags LIKE '%\"' || {0} || '\"%' ESCAPE '\\'", escaped);
        }

        // 执行分页查询
        Page<BookInfo> result = this.page(page, wrapper);
        // 信息过滤
        Page<BookInfoListVo> voPage = new Page<>();
        voPage.setTotal(result.getTotal());
        voPage.setCurrent(result.getCurrent());
        voPage.setSize(result.getSize());
        voPage.setRecords(result.getRecords().stream().map(this::convertToVo).toList());
        redisTemplate.opsForValue().set(cacheKey, voPage, Duration.ofMinutes(30));
        return voPage;
    }

    @Override
    public List<BookInfoListVo> queryBookListByAuthorId(Long userId) {
        if (userId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        AuthorInfo authorInfo = resolveAuthorInfo(userId, false);
        if (authorInfo == null) {
            // 尚无作者档案：视为新用户，返回空列表（前端引导新建作品）
            return List.of();
        }
        Long authorId = authorInfo.getId();
        List<BookInfo> list = this.list(new LambdaQueryWrapper<BookInfo>().eq(BookInfo::getAuthorId, authorId));
        return list.stream().map(this::convertToVo).toList();
    }

    @Override
    public BookInfoListVo queryBookInfoById(Long bookId) {
        BookInfo bookInfo = this.getById(bookId);
        return convertToVo(bookInfo);
    }

    /**
     * B5 标签归一：null 原样返回（调用方据此区分「不变更」与「清空」）；
     * 非 null 时逐项 trim、丢弃空白、按序去重，并校验单项 ≤20 字、总数 ≤10。
     */
    private List<String> normalizeTags(List<String> tags) {
        if (tags == null) {
            return null;
        }
        List<String> normalized = new ArrayList<>();
        for (String raw : tags) {
            String tag = raw == null ? "" : raw.trim();
            if (tag.isEmpty() || normalized.contains(tag)) {
                continue;
            }
            ThrowsUtils.throwIf(tag.length() > 20, ErrorCode.PARAMS_ERROR, "单个标签不能超过 20 字");
            normalized.add(tag);
        }
        ThrowsUtils.throwIf(normalized.size() > 10, ErrorCode.PARAMS_ERROR, "标签最多 10 个");
        return normalized;
    }

    /**
     * B3 分类解析：null/0 表示不选分类返回 null；负数或查无此分类拒绝。
     * 调用方保证 categoryId 已通过非负校验（update 入口单独校验后传入正数）。
     */
    private BookCategory resolveCategory(Long categoryId) {
        if (categoryId == null || categoryId == 0) {
            return null;
        }
        ThrowsUtils.throwIf(categoryId < 0, ErrorCode.PARAMS_ERROR, "分类ID不合法");
        BookCategory category = bookCategoryService.getById(categoryId);
        ThrowsUtils.throwIf(category == null, ErrorCode.PARAMS_ERROR, "所选分类不存在");
        return category;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BookInfoListVo createBook(BookCreateRequest request) {
        if (request == null || StringUtils.isBlank(request.getBookName())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "书名不能为空");
        }
        // 与编辑路径同口径的长度闸门（建书入口此前对简介/方向无任何上限）
        ThrowsUtils.throwIf(request.getBookName().trim().length() > 100, ErrorCode.PARAMS_ERROR, "书名不能超过 100 字");
        ThrowsUtils.throwIf(request.getBookDesc() != null && request.getBookDesc().trim().length() > 5_000,
                ErrorCode.PARAMS_ERROR, "简介不能超过 5000 字");
        Long currentUserId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(currentUserId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录再创建作品");
        // 显式作者 ID 仅在它属于当前账号时使用。
        Long authorId = request.getAuthorId();
        AuthorInfo authorInfo;
        if (authorId == null || authorId <= 0) {
            authorInfo = resolveAuthorInfo(currentUserId, true);
        } else {
            authorInfo = authorInfoService.getById(authorId);
            ThrowsUtils.throwIf(authorInfo == null || !currentUserId.equals(authorInfo.getUserId()),
                    ErrorCode.FORBIDDEN_ERROR, "作者档案不属于当前账号");
        }
        String authorName = authorInfo.getPenName();

        BookInfo bookInfo = new BookInfo();
        bookInfo.setBookName(request.getBookName().trim());
        bookInfo.setBookDesc(request.getBookDesc());
        // B3：选定分类时分类为准（落 categoryId/categoryName 且方向取分类所属方向）；不选则沿用自由文本方向
        BookCategory category = resolveCategory(request.getCategoryId());
        if (category != null) {
            bookInfo.setCategoryId(category.getId());
            bookInfo.setCategoryName(category.getName());
            bookInfo.setWorkDirection(category.getWorkDirection());
        } else {
            String workDirection = StringUtils.isNotBlank(request.getWorkDirection())
                    ? request.getWorkDirection().trim() : "男频";
            ThrowsUtils.throwIf(workDirection.length() > 20, ErrorCode.PARAMS_ERROR, "作品方向不能超过 20 字");
            bookInfo.setWorkDirection(workDirection);
        }
        List<String> createTags = normalizeTags(request.getTags());
        if (createTags != null) {
            bookInfo.setTags(JsonUtil.toJson(createTags));
        }
        bookInfo.setAuthorId(authorInfo.getId());
        bookInfo.setAuthorName(StringUtils.isNotBlank(authorName) ? authorName : request.getBookName().trim());
        bookInfo.setBookStatus(0); // 连载中
        bookInfo.setVisitCount(0L);
        bookInfo.setScore(0);
        bookInfo.setWordCount(0);
        bookInfo.setIsVip(0);
        java.util.Date now = new java.util.Date();
        bookInfo.setCreateTime(now);
        bookInfo.setUpdateTime(now);
        boolean saved = this.save(bookInfo);
        ThrowsUtils.throwIf(!saved, ErrorCode.SYSTEM_ERROR, "新建作品失败");
        // 清理首页列表缓存，确保新作品即时可见
        clearBookListCache();
        return convertToVo(bookInfo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BookInfoListVo updateBookInfo(BookInfoUpdateRequest request) {
        ThrowsUtils.throwIf(request == null || request.getBookId() == null || request.getBookId() <= 0,
                ErrorCode.PARAMS_ERROR, "无效的作品ID");
        String bookName = request.getBookName();
        ThrowsUtils.throwIf(bookName == null || bookName.isBlank(), ErrorCode.PARAMS_ERROR, "书名不能为空");
        bookName = bookName.trim();
        ThrowsUtils.throwIf(bookName.length() > 100, ErrorCode.PARAMS_ERROR, "书名不能超过 100 字");
        String bookDesc = request.getBookDesc() == null ? "" : request.getBookDesc().trim();
        ThrowsUtils.throwIf(bookDesc.length() > 5_000, ErrorCode.PARAMS_ERROR, "简介不能超过 5000 字");
        String workDirection = request.getWorkDirection() == null ? "" : request.getWorkDirection().trim();

        BookInfo bookInfo = this.getById(request.getBookId());
        ThrowsUtils.throwIf(bookInfo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");

        // 只更新可编辑字段；bookStatus（B2）为显式可编辑项，须先通过 0/1 取值校验
        Integer bookStatus = request.getBookStatus();
        ThrowsUtils.throwIf(bookStatus != null && bookStatus != 0 && bookStatus != 1,
                ErrorCode.PARAMS_ERROR, "完结状态取值无效");
        BookInfo update = new BookInfo();
        update.setId(bookInfo.getId());
        update.setBookName(bookName);
        update.setBookDesc(bookDesc);
        if (bookStatus != null) {
            update.setBookStatus(bookStatus);
        }
        // B3 分类：null 不变更；正数设为该分类（方向以分类为准）；0 清空（主 patch 的 null 列会被 MP 跳过，单独走 wrapper 置空）
        Long categoryId = request.getCategoryId();
        ThrowsUtils.throwIf(categoryId != null && categoryId < 0, ErrorCode.PARAMS_ERROR, "分类ID不合法");
        BookCategory category = categoryId != null && categoryId > 0 ? resolveCategory(categoryId) : null;
        if (category != null) {
            update.setCategoryId(category.getId());
            update.setCategoryName(category.getName());
            update.setWorkDirection(category.getWorkDirection());
        } else if (!workDirection.isEmpty()) {
            if (workDirection.length() > 20) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "作品方向不能超过 20 字");
            }
            update.setWorkDirection(workDirection);
        }
        // B5 标签：null 不变更；空列表清空为 []；非空经归一（trim/去重/限长限量）后以 JSON 写入
        List<String> normalizedTags = normalizeTags(request.getTags());
        if (normalizedTags != null) {
            update.setTags(JsonUtil.toJson(normalizedTags));
        }
        update.setUpdateTime(new Date());
        ThrowsUtils.throwIf(!this.updateById(update), ErrorCode.SYSTEM_ERROR, "更新作品信息失败");
        if (categoryId != null && categoryId == 0) {
            this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BookInfo>()
                    .eq(BookInfo::getId, bookInfo.getId())
                    .set(BookInfo::getCategoryId, null)
                    .set(BookInfo::getCategoryName, null));
        }
        // 清理首页列表缓存，确保改名即时可见
        clearBookListCache();
        return convertToVo(this.getById(request.getBookId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteBook(Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        BookInfo bookInfo = this.getById(bookId);
        // @TableLogic 下 getById 已过滤已删除行：重复删除同样按不存在拒绝，幂等语义清晰
        ThrowsUtils.throwIf(bookInfo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        boolean removed = this.removeById(bookId);
        ThrowsUtils.throwIf(!removed, ErrorCode.SYSTEM_ERROR, "删除作品失败");
        clearBookListCache();
        clearStatusChangeCaches(bookId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String uploadBookCover(Long bookId, MultipartFile file) {
        ThrowsUtils.throwIf(file == null || file.isEmpty(), ErrorCode.PARAMS_ERROR, "封面文件不能为空");
        ThrowsUtils.throwIf(file.getSize() > MAX_COVER_BYTES, ErrorCode.PARAMS_ERROR, "封面大小不能超过 2MB");
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        int dot = filename.lastIndexOf('.');
        String extension = dot >= 0 ? filename.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
        ThrowsUtils.throwIf(!COVER_EXTENSIONS.contains(extension), ErrorCode.PARAMS_ERROR,
                "封面仅支持 jpg、png、webp 格式");
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!COVER_CONTENT_TYPES.contains(contentType), ErrorCode.PARAMS_ERROR,
                "封面类型不受支持，仅支持 jpg、png、webp 图片");

        BookInfo bookInfo = this.getById(bookId);
        ThrowsUtils.throwIf(bookInfo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        String oldPicUrl = bookInfo.getPicUrl();

        // DEF-09：魔数 + 可解码校验，jpg/png 重编码落库（剥离附加数据），杜绝纯文本改名图片入库
        byte[] sanitized;
        try {
            sanitized = com.linpj.novel.create.common.utils.ImageGuard.sanitize(file.getBytes(), extension);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "封面文件读取失败");
        }
        String newPicUrl = fileUtil.upload(sanitized, "cover." + extension, contentType);
        BookInfo update = new BookInfo();
        update.setId(bookInfo.getId());
        update.setPicUrl(newPicUrl);
        update.setUpdateTime(new Date());
        if (!this.updateById(update)) {
            // 落库失败：清理刚上传的新对象，避免存储孤儿；旧封面保持不动
            deleteCoverObjectQuietly(newPicUrl);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "封面更新失败");
        }
        // 替换成功后才清理旧对象；清理失败只记警告，不反噬已成功的替换
        if (oldPicUrl != null && !oldPicUrl.isBlank()) {
            deleteCoverObjectQuietly(oldPicUrl);
        }
        clearBookListCache();
        return newPicUrl;
    }

    @Override
    public void exportBook(Long bookId, String format, String source, java.io.OutputStream out) {
        String fmt = format == null || format.isBlank() ? "txt" : format.trim().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!"txt".equals(fmt) && !"md".equals(fmt),
                ErrorCode.PARAMS_ERROR, "导出格式仅支持 txt 或 md");
        String src = source == null || source.isBlank() ? "published" : source.trim().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!"published".equals(src) && !"draft".equals(src),
                ErrorCode.PARAMS_ERROR, "导出来源仅支持 published 或 draft");
        BookInfo bookInfo = this.getById(bookId);
        ThrowsUtils.throwIf(bookInfo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        boolean markdown = "md".equals(fmt);
        try (java.io.BufferedWriter writer = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8))) {
            writeExportHeader(writer, bookInfo, markdown);
            if ("draft".equals(src)) {
                writeDraftExport(writer, bookInfo.getId(), markdown);
            } else {
                writePublishedExport(writer, bookInfo.getId(), markdown);
            }
            writer.flush();
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "全书导出失败");
        }
    }

    /** 写入导出请求头 */
    private void writeExportHeader(java.io.BufferedWriter writer, BookInfo bookInfo, boolean markdown) throws java.io.IOException {
        String author = StringUtils.isBlank(bookInfo.getAuthorName()) ? "佚名" : bookInfo.getAuthorName();
        String desc = StringUtils.isBlank(bookInfo.getBookDesc()) ? "（无简介）" : bookInfo.getBookDesc().trim();
        if (markdown) {
            writer.write("# 《" + bookInfo.getBookName() + "》\n\n");
            writer.write("作者：" + author + "\n\n");
            writer.write("简介：" + desc + "\n\n");
        } else {
            writer.write("《" + bookInfo.getBookName() + "》\n");
            writer.write("作者：" + author + "\n");
            writer.write("简介：" + desc + "\n\n");
        }
    }

    /** 写入已发布导出 */
    private void writePublishedExport(java.io.BufferedWriter writer, Long bookId, boolean markdown) throws java.io.IOException {
        List<BookChapter> chapters = new ArrayList<>(bookChapterService.list(new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getBookId, bookId)
                .orderBy(true, true, BookChapter::getChapterNum)));
        chapters.sort(java.util.Comparator.comparing(c -> c.getChapterNum() == null ? Integer.MAX_VALUE : c.getChapterNum()));
        Map<Long, String> contentByChapterId = new HashMap<>();
        if (!chapters.isEmpty()) {
            List<Long> ids = chapters.stream().map(BookChapter::getId).toList();
            for (BookContent content : bookContentService.list(new LambdaQueryWrapper<BookContent>()
                    .in(BookContent::getChapterId, ids))) {
                contentByChapterId.put(content.getChapterId(), content.getContent());
            }
        }
        for (BookChapter chapter : chapters) {
            writeExportChapter(writer, markdown, chapter.getChapterNum(), chapter.getChapterName(), null,
                    contentByChapterId.getOrDefault(chapter.getId(), ""));
        }
    }

    /** 写入草稿导出 */
    private void writeDraftExport(java.io.BufferedWriter writer, Long bookId, boolean markdown) throws java.io.IOException {
        List<CreateBook> drafts = new ArrayList<>(createBookMapper.selectList(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId)
                .orderBy(true, true, CreateBook::getNumber)));
        drafts.sort(java.util.Comparator.comparing(d -> d.getNumber() == null ? Integer.MAX_VALUE : d.getNumber()));
        for (CreateBook draft : drafts) {
            // 未发布的草稿在导出件中显式标注，与发布版可区分
            String suffix = draft.getPublishedTime() == null ? "（草稿）" : null;
            writeExportChapter(writer, markdown, draft.getNumber(), draft.getTitle(), suffix,
                    ChapterText.plainText(draft.getContent()));
        }
    }

    /** 写入导出章节 */
    private void writeExportChapter(java.io.BufferedWriter writer, boolean markdown, Integer number,
                                     String title, String suffix, String content) throws java.io.IOException {
        String heading = "第" + (number == null ? "?" : number) + "章 " + (title == null ? "" : title)
                + (suffix == null ? "" : suffix);
        writer.write(markdown ? "## " + heading + "\n\n" : heading + "\n");
        writer.write(content == null ? "" : content.trim());
        writer.write("\n\n");
    }

    /** 封面对象清理是尽力而为：失败记警告（存储侧孤儿可后续巡检），不抛出影响主流程 */
    private void deleteCoverObjectQuietly(String url) {
        try {
            fileUtil.deleteByUrl(url);
        } catch (RuntimeException e) {
            log.warn("封面对象清理失败: url={}, error={}", url, e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishBook(Long bookId) {
        publishBook(new BookPublishRequest(bookId, null));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishBook(BookPublishRequest request) {
        Long bookId = request.bookId();
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR);
        Map<Long, Long> requested = requestedVersions(request.chapters());
        // 同书发布串行，章节锁覆盖版本校验到事务提交。
        BookInfo bookInfo = this.getOne(new LambdaQueryWrapper<BookInfo>()
                .eq(BookInfo::getId, bookId).last("FOR UPDATE"));
        ThrowsUtils.throwIf(bookInfo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");

        List<CreateBook> drafts = createBookMapper.selectList(
                new LambdaQueryWrapper<CreateBook>()
                        .eq(CreateBook::getBookId, bookId)
                        .in(!requested.isEmpty(), CreateBook::getId, requested.keySet())
                        .orderByAsc(CreateBook::getNumber)
                        .last("FOR UPDATE"));
        ThrowsUtils.throwIf(!requested.isEmpty() && drafts.size() != requested.size(),
                ErrorCode.PARAMS_ERROR, "所选章节不存在或不属于该作品");
        List<PublicationDraft> publishable = new ArrayList<>();
        for (CreateBook draft : drafts) {
            ThrowsUtils.throwIf(!requested.isEmpty()
                            && !requested.get(draft.getId()).equals(draft.getContentRevision()),
                    ErrorCode.CONFLICT_ERROR, "章节版本已变化，请重新加载后选择发布");
            String text = ChapterText.plainText(draft.getContent());
            if (ChapterText.isEmpty(text) && requested.isEmpty()) {
                continue;
            }
            ThrowsUtils.throwIf(ChapterText.isEmpty(text), ErrorCode.PARAMS_ERROR,
                    "第" + draft.getNumber() + "章没有可发布正文");
            ThrowsUtils.throwIf(draft.getNumber() == null || draft.getNumber() <= 0,
                    ErrorCode.PARAMS_ERROR, "存在缺少有效章号的草稿");
            ThrowsUtils.throwIf(draft.getTitle() == null || draft.getTitle().isBlank(),
                    ErrorCode.PARAMS_ERROR, "第" + draft.getNumber() + "章标题为空");
            publishable.add(new PublicationDraft(draft, text));
        }
        ThrowsUtils.throwIf(publishable.isEmpty(), ErrorCode.PARAMS_ERROR, "尚无非空章节草稿可发布");

        List<BookChapter> existingChapters = bookChapterService.list(
                new LambdaQueryWrapper<BookChapter>().eq(BookChapter::getBookId, bookId));
        Map<Integer, BookChapter> existingByNum = new HashMap<>();
        for (BookChapter c : existingChapters) {
            existingByNum.put(c.getChapterNum(), c);
        }

        Date now = new Date();
        List<Long> changedChapterIds = new ArrayList<>();
        for (PublicationDraft publication : publishable) {
            changedChapterIds.add(writePublication(
                    publication, existingByNum.get(publication.draft().getNumber()), now));
        }

        List<BookChapter> readable = bookChapterService.listReadable(bookId);
        ThrowsUtils.throwIf(readable.isEmpty(), ErrorCode.SYSTEM_ERROR, "发布后未找到有效正文");
        BookChapter lastChapter = readable.get(readable.size() - 1);
        BookInfo update = new BookInfo();
        update.setId(bookId);
        update.setWordCount(readable.stream().map(BookChapter::getWordCount)
                .filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).sum());
        update.setLastChapterId(lastChapter.getId());
        update.setLastChapterName(lastChapter.getChapterName());
        update.setLastChapterUpdateTime(lastChapter.getUpdateTime());
        // B2：发布不再重置完结状态——已标记完结的作品追加发布章节后仍为已完结
        update.setUpdateTime(now);
        ThrowsUtils.throwIf(!this.updateById(update), ErrorCode.SYSTEM_ERROR, "更新作品发布统计失败");

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    clearPublicationCaches(bookId, changedChapterIds);
                }
            });
        } else {
            clearPublicationCaches(bookId, changedChapterIds);
        }
    }

    /** requested版本 */
    private static Map<Long, Long> requestedVersions(List<BookPublishRequest.ChapterVersion> chapters) {
        if (chapters == null) {
            return Map.of();
        }
        ThrowsUtils.throwIf(chapters.isEmpty(), ErrorCode.PARAMS_ERROR, "请至少选择一章发布");
        Map<Long, Long> requested = new HashMap<>();
        for (BookPublishRequest.ChapterVersion chapter : chapters) {
            ThrowsUtils.throwIf(chapter == null || chapter.chapterId() == null || chapter.chapterId() <= 0
                            || chapter.contentRevision() == null || chapter.contentRevision() <= 0,
                    ErrorCode.PARAMS_ERROR, "章节 ID 和版本必须为正整数");
            ThrowsUtils.throwIf(requested.putIfAbsent(chapter.chapterId(), chapter.contentRevision()) != null,
                    ErrorCode.PARAMS_ERROR, "所选章节重复");
        }
        return requested;
    }

    /** 写入发布记录 */
    private Long writePublication(PublicationDraft publication, BookChapter chapter, Date now) {
        CreateBook draft = publication.draft();
        if (chapter == null) {
            chapter = new BookChapter();
            chapter.setBookId(draft.getBookId());
            chapter.setChapterNum(draft.getNumber());
            chapter.setIsVip(0);
            chapter.setCreateTime(now);
        }
        chapter.setChapterName(draft.getTitle());
        chapter.setWordCount(ChapterText.countWords(publication.text()));
        chapter.setSourceDraftId(draft.getId());
        chapter.setSourceContentRevision(draft.getContentRevision());
        chapter.setUpdateTime(now);
        boolean saved = chapter.getId() == null ? bookChapterService.save(chapter) : bookChapterService.updateById(chapter);
        ThrowsUtils.throwIf(!saved || chapter.getId() == null, ErrorCode.SYSTEM_ERROR, "写入发布章节失败");

        BookContent content = bookContentService.getOne(new LambdaQueryWrapper<BookContent>()
                .eq(BookContent::getChapterId, chapter.getId()));
        if (content == null) {
            content = new BookContent();
            content.setChapterId(chapter.getId());
            content.setCreateTime(now);
        }
        content.setContent(publication.text());
        content.setUpdateTime(now);
        saved = content.getId() == null ? bookContentService.save(content) : bookContentService.updateById(content);
        ThrowsUtils.throwIf(!saved, ErrorCode.SYSTEM_ERROR, "写入发布正文失败");

        int updated = createBookMapper.recordPublication(draft.getId(), draft.getContentRevision(), now);
        ThrowsUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新草稿发布时间失败");
        return chapter.getId();
    }

    /** 清空发布记录缓存 */
    private void clearPublicationCaches(Long bookId, List<Long> chapterIds) {
        clearBookListCache();
        try {
            List<String> keys = new ArrayList<>(chapterIds.stream()
                    .map(id -> CacheConsts.BOOK_CONTENT_CACHE_KEY + id).toList());
            var directoryKeys = redisTemplate.keys(CacheConsts.BOOK_CHAPTER_LIST_CACHE_KEY + ":" + bookId + ":*");
            if (directoryKeys != null) {
                keys.addAll(directoryKeys);
            }
            redisTemplate.delete(keys);
        } catch (Exception e) {
            log.warn("清理发布章节缓存失败: bookId={}", bookId, e);
        }
    }

    /** 删除等状态变更后的缓存清理：目录缓存按 bookId 前缀清空，并清掉该书所有章节的正文缓存（A3；
     *  正文缓存命中路径不查父书状态，靠这里的主动清理保证删书后直读立刻失效） */
    private void clearStatusChangeCaches(Long bookId) {
        try {
            List<String> keys = new ArrayList<>();
            var directoryKeys = redisTemplate.keys(CacheConsts.BOOK_CHAPTER_LIST_CACHE_KEY + ":" + bookId + ":*");
            if (directoryKeys != null && !directoryKeys.isEmpty()) {
                keys.addAll(directoryKeys);
            }
            var chapters = bookChapterService.list(new LambdaQueryWrapper<BookChapter>()
                    .select(BookChapter::getId)
                    .eq(BookChapter::getBookId, bookId));
            if (chapters != null) {
                chapters.forEach(chapter -> keys.add(CacheConsts.BOOK_CONTENT_CACHE_KEY + chapter.getId()));
            }
            if (!keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception e) {
            log.warn("清理作品目录缓存失败: bookId={}", bookId, e);
        }
    }

    /** 发布记录草稿记录类 */
    private record PublicationDraft(CreateBook draft, String text) {
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementReadingCount(Long bookId) {
        incrementReadingCount(bookId, UserStatusContext.getCurrentUserId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementReadingCount(Long bookId, Long userId) {
        incrementReadingCount(bookId, userId, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementReadingCount(Long bookId, Long userId, String clientIp) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR);
        // 同一用户/IP 10 分钟内对同书只计一次访问（前端已按章去重，这里再兜底挡住接口直刷榜；
        // 公开端点匿名调用同样按 IP 去重，否则脚本循环 POST 即可刷榜）
        Long currentUserId = userId != null && userId > 0 ? userId : UserStatusContext.getCurrentUserId();
        String dedupKey = currentUserId != null && currentUserId > 0
                ? "read:count:" + currentUserId + ":" + bookId
                : (clientIp != null && !clientIp.isBlank() ? "read:count:anon:" + clientIp.trim() + ":" + bookId : null);
        if (dedupKey != null) {
            Boolean first = redisTemplate.opsForValue().setIfAbsent(dedupKey, "1", Duration.ofMinutes(10));
            if (Boolean.FALSE.equals(first)) {
                return;
            }
        }
        // 原子自增单列更新：并发不丢计数，也不会用整行旧值覆盖并发编辑；已软删书不计数
        boolean updated = this.update(new LambdaUpdateWrapper<BookInfo>()
                .eq(BookInfo::getId, bookId)
                .eq(BookInfo::getIsDeleted, 0)
                .setSql("visit_count = COALESCE(visit_count, 0) + 1"));
        if (!updated) {
            return;
        }
        // T9：同步当日统计（与累计值同事务；统计表不可用绝不阻断阅读计数主链路）
        try {
            incrementDailyVisit(bookId);
        } catch (RuntimeException e) {
            log.warn("当日阅读统计写入失败（不阻断计数）: bookId={}, error={}", bookId, e.getMessage());
        }
    }

    /** incrementDailyVisit */
    private void incrementDailyVisit(Long bookId) {
        if (bookVisitDailyMapper == null) return;
        // 原子 upsert（终审 Important-2）：并发首读走 ON CONFLICT 不再先查后写撞唯一键
        bookVisitDailyMapper.upsertDaily(bookId, java.time.LocalDate.now());
    }

    @Override
    public List<BookInfoListVo> queryRanking(int limit) {
        return queryRanking(limit, "TOTAL", null);
    }

    @Override
    public List<BookInfoListVo> queryRanking(int limit, String period, Long categoryId) {
        if (limit <= 0 || limit > 100) {
            limit = 20;
        }
        String normalizedPeriod = period == null ? "TOTAL" : period.trim().toUpperCase(java.util.Locale.ROOT);
        // DEF-16：非法 period 明确 40000，不再静默归一总榜（前端固定 tab，但公开 API 可传任意值）
        if (!"DAY".equals(normalizedPeriod) && !"WEEK".equals(normalizedPeriod)
                && !"TOTAL".equals(normalizedPeriod)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "榜单周期不合法");
        }
        if ("TOTAL".equals(normalizedPeriod)) {
            LambdaQueryWrapper<BookInfo> rankingWrapper = new LambdaQueryWrapper<>();
            excludeTestBooks(rankingWrapper);
            rankingWrapper.gt(BookInfo::getVisitCount, 0);
            if (categoryId != null) {
                rankingWrapper.eq(BookInfo::getCategoryId, categoryId);
            }
            rankingWrapper.orderByDesc(BookInfo::getVisitCount)
                    .last("LIMIT " + limit);
            List<BookInfo> list = this.list(rankingWrapper);
            return list.stream().map(this::convertToVo).toList();
        }
        // 日/周榜：按日统计窗口求和；分类过滤在载入书籍后收窄（聚合池放宽到 500 防分类饿死）
        if (bookVisitDailyMapper == null) {
            return List.of();
        }
        java.time.LocalDate since = "DAY".equals(normalizedPeriod)
                ? java.time.LocalDate.now()
                : java.time.LocalDate.now().minusDays(6);
        int aggLimit = categoryId == null ? limit : 500;
        List<BookVisitDaily> aggregates = bookVisitDailyMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BookVisitDaily>()
                .select("book_id AS book_id", "SUM(visit_count) AS visit_count")
                .ge("stat_date", since)
                .groupBy("book_id")
                .orderByDesc("visit_count")
                .last("LIMIT " + aggLimit));
        if (aggregates.isEmpty()) {
            return List.of();
        }
        List<BookVisitDaily> sortedAggregates = new ArrayList<>(aggregates);
        sortedAggregates.sort((a, b) -> Integer.compare(
                b.getVisitCount() == null ? 0 : b.getVisitCount(),
                a.getVisitCount() == null ? 0 : a.getVisitCount()));
        List<Long> ids = sortedAggregates.stream().map(BookVisitDaily::getBookId).filter(java.util.Objects::nonNull).toList();
        Map<Long, BookInfo> byId = new HashMap<>();
        for (BookInfo book : listByIds(ids)) {
            byId.put(book.getId(), book);
        }
        List<BookInfoListVo> result = new ArrayList<>();
        for (BookVisitDaily agg : sortedAggregates) {
            BookInfo book = byId.get(agg.getBookId());
            if (book == null || Integer.valueOf(1).equals(book.getIsDeleted())) continue;
            if (Integer.valueOf(1).equals(book.getIsTest())) continue;
            if (categoryId != null && !categoryId.equals(book.getCategoryId())) continue;
            BookInfoListVo vo = convertToVo(book);
            vo.setPeriodVisits(agg.getVisitCount() == null ? 0L : agg.getVisitCount().longValue());
            result.add(vo);
            if (result.size() >= limit) break;
        }
        return result;
    }

    // ---------- 私有辅助 ----------

    /**
     * 展示侧排除测试书（T5）：NULL 视作正式书（列上线前的存量行容错）；
     * 作者工作台/个人书架等本人视角不调用本方法，不受影响。
     */
    private void excludeTestBooks(LambdaQueryWrapper<BookInfo> wrapper) {
        wrapper.and(w -> w.isNull(BookInfo::getIsTest).or().eq(BookInfo::getIsTest, 0));
    }

    /**
     * 解析作者：委托 AuthorInfoService 统一实现（无档案时按需创建）。
     */
    private AuthorInfo resolveAuthorInfo(Long userId, boolean createIfAbsent) {
        return authorInfoService.resolveByUserId(userId, createIfAbsent);
    }

    /** 清空书籍列出缓存 */
    private void clearBookListCache() {
        try {
            List<String> keys = new java.util.ArrayList<>();
            java.util.Set<String> all = redisTemplate.keys(CacheConsts.REDIS_CACHE_PREFIX + ":*");
            if (all != null) {
                keys.addAll(all);
            }
            if (!keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception e) {
            log.warn("清理作品列表缓存失败", e);
        }
    }

    /** 展示排序白名单（T8）：仅三值，其余归一 LATEST，排序列永不来自客户端原文。 */
    private String normalizeSort(String sort) {
        if (sort == null) return "LATEST";
        return switch (sort.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "HOTTEST" -> "HOTTEST";
            case "WORD_COUNT" -> "WORD_COUNT";
            default -> "LATEST";
        };
    }

    /** 应用书籍排序 */
    private void applyBookSort(LambdaQueryWrapper<BookInfo> wrapper, String normalizedSort) {
        switch (normalizedSort) {
            case "HOTTEST" -> wrapper.orderByDesc(BookInfo::getVisitCount).orderByDesc(BookInfo::getCreateTime);
            case "WORD_COUNT" -> wrapper.orderByDesc(BookInfo::getWordCount).orderByDesc(BookInfo::getCreateTime);
            default -> wrapper.orderByDesc(BookInfo::getCreateTime);
        }
    }

    @Override
    public Page<BookInfoListVo> searchBooks(String keyword, long pageNum, long pageSize) {
        // 旧三参签名保留：沿用既有「热度优先」默认排序（T8 前端改走四参显式排序）
        return searchBooks(keyword, pageNum, pageSize, "HOTTEST");
    }

    @Override
    public Page<BookInfoListVo> searchBooks(String keyword, long pageNum, long pageSize, String sort) {
        long pNum = Math.max(pageNum, 1);
        long pSize = Math.min(Math.max(pageSize, 1), 100);
        Page<BookInfoListVo> page = new Page<>(pNum, pSize);
        if (StringUtils.isBlank(keyword)) {
            page.setTotal(0);
            page.setRecords(List.of());
            return page;
        }
        // LIKE 通配符转义（同 BUG-15 范式）：用户输入的 %/_ 只按字面匹配
        String escaped = keyword.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String pattern = "%" + escaped + "%";
        LambdaQueryWrapper<BookInfo> wrapper = new LambdaQueryWrapper<BookInfo>()
                .and(w -> w.apply("book_name LIKE {0} ESCAPE '\\'", pattern)
                        .or()
                        .apply("author_name LIKE {0} ESCAPE '\\'", pattern));
        applyBookSort(wrapper, normalizeSort(sort));
        excludeTestBooks(wrapper);
        Page<BookInfo> result = this.page(new Page<>(pNum, pSize), wrapper);
        page.setTotal(result.getTotal());
        page.setPages(result.getPages());
        page.setRecords(result.getRecords().stream().map(this::convertToVo).toList());
        return page;
    }

    @Override
    public com.linpj.novel.create.module.user.pojo.AuthorPublicVo getAuthorPublicProfile(Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        AuthorInfo author = authorInfoService.getById(authorId);
        ThrowsUtils.throwIf(author == null, ErrorCode.NOT_FOUND_ERROR, "作者不存在");
        LambdaQueryWrapper<BookInfo> publicBooksQuery = new LambdaQueryWrapper<BookInfo>()
                .eq(BookInfo::getAuthorId, authorId)
                .orderByDesc(BookInfo::getUpdateTime);
        excludeTestBooks(publicBooksQuery);
        List<BookInfo> books = this.list(publicBooksQuery);
        // 可见性口径与详情页一致：存在可读（已发布）章节才在他人视角出现
        List<BookInfoListVo> published = books.stream()
                .filter(book -> {
                    List<BookChapter> readable = bookChapterService.listReadable(book.getId());
                    return readable != null && !readable.isEmpty();
                })
                .map(this::convertToVo)
                .toList();
        com.linpj.novel.create.module.user.pojo.AuthorPublicVo vo = new com.linpj.novel.create.module.user.pojo.AuthorPublicVo();
        vo.setAuthorId(author.getId());
        vo.setUserId(author.getUserId());
        vo.setPenName(author.getPenName());
        vo.setWorkDirection(author.getWorkDirection());
        vo.setBooks(published);
        // T11 统计条：字数/阅读为已发布作品汇总，粉丝数读关注表（未注入时按 0 容错）
        vo.setTotalWordCount(published.stream().mapToLong(b -> b.getWordCount() == null ? 0L : b.getWordCount()).sum());
        vo.setTotalVisits(published.stream().mapToLong(b -> b.getVisitCount() == null ? 0L : b.getVisitCount()).sum());
        long followers = 0L;
        if (authorFollowMapper != null) {
            Long count = authorFollowMapper.selectCount(new LambdaQueryWrapper<com.linpj.novel.create.module.user.pojo.AuthorFollow>()
                    .eq(com.linpj.novel.create.module.user.pojo.AuthorFollow::getAuthorId, authorId));
            followers = count == null ? 0L : count;
        }
        vo.setFollowerCount(followers);
        return vo;
    }

    // 提取缓存 key 构建逻辑
    private String buildCacheKey(BookPageRequest request) {
        // v2：T5 起展示查询排除测试书，旧版本缓存（30 分钟）直接失效不等自然过期
        return String.format("%s:v2:%s:%s:%s:%s:%s:%s",
                CacheConsts.REDIS_CACHE_PREFIX,
                request.getCategoryId() != null ? request.getCategoryId() : "all",
                request.getWorkDirection() != null ? request.getWorkDirection() : "all",
                StringUtils.isBlank(request.getTag()) ? "all" : request.getTag().trim(),
                request.getPageNum(),
                request.getPageSize(),
                request.getSortMode() != null ? request.getSortMode() : "LATEST");
    }

    @Override
    public List<BookInfoListVo> listVoByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return listByIds(ids).stream().map(this::convertToVo).toList();
    }

    // 提取 VO 转换逻辑
    private BookInfoListVo convertToVo(BookInfo bookInfo) {
        if (bookInfo == null) {
            return null;
        }
        BookInfoListVo vo = new BookInfoListVo();
        vo.setId(bookInfo.getId());
        vo.setWorkDirection(bookInfo.getWorkDirection());
        vo.setCategoryId(bookInfo.getCategoryId());
        vo.setCategoryName(bookInfo.getCategoryName());
        vo.setPicUrl(bookInfo.getPicUrl());
        vo.setBookName(bookInfo.getBookName());
        vo.setAuthorId(bookInfo.getAuthorId());
        vo.setAuthorName(bookInfo.getAuthorName());
        vo.setBookDesc(bookInfo.getBookDesc());
        vo.setScore(bookInfo.getScore());
        vo.setBookStatus(bookInfo.getBookStatus());
        vo.setVisitCount(bookInfo.getVisitCount());
        vo.setWordCount(bookInfo.getWordCount());
        vo.setCommentCount(bookInfo.getCommentCount());
        vo.setLastChapterId(bookInfo.getLastChapterId());
        vo.setLastChapterName(bookInfo.getLastChapterName());
        vo.setLastChapterUpdateTime(bookInfo.getLastChapterUpdateTime());
        vo.setIsVip(bookInfo.getIsVip());
        vo.setCreateTime(bookInfo.getCreateTime());
        List<String> tagsList = JsonUtil.fromJson(bookInfo.getTags(), new TypeToken<List<String>>() {
        }.getType());
        vo.setTags(tagsList);
        return vo;
    }
}
