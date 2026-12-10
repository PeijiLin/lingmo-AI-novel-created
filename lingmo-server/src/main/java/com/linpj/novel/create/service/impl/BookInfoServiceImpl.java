package com.linpj.novel.create.service.impl;
import java.time.Duration;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.constant.CacheConsts;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.BookInfoMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.pojo.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.pojo.dto.BookPageRequest;
import com.linpj.novel.create.pojo.dto.BookPublishRequest;
import com.linpj.novel.create.pojo.entity.AuthorInfo;
import com.linpj.novel.create.pojo.entity.BookChapter;
import com.linpj.novel.create.pojo.entity.BookContent;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;
import com.linpj.novel.create.service.AuthorInfoService;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookContentService;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.CommonHandle;
import com.linpj.novel.create.utils.JsonUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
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

    private final RedisTemplate<String, Object> redisTemplate;

    private final AuthorInfoService authorInfoService;

    private final BookChapterService bookChapterService;

    private final BookContentService bookContentService;

    @Resource
    private CreateBookMapper createBookMapper;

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
        String cacheKey = buildCacheKey(bookPageRequest);

        // 尝试从缓存获取
        Page<BookInfoListVo> cachedPage = (Page<BookInfoListVo>) redisTemplate.opsForValue().get(cacheKey);
        if (cachedPage != null) {
            return cachedPage;
        }
        // 创建分页对象
        Page<BookInfo> page = new Page<>(bookPageRequest.getPageNum(), bookPageRequest.getPageSize());

        // 创建查询条件
        LambdaQueryWrapper<BookInfo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BookInfo::getBookStatus, 0); // 连载中的书籍
        wrapper.orderByDesc(BookInfo::getCreateTime); // 按创建时间倒序
        if (bookPageRequest.getCategoryId() != null) {
            wrapper.eq(BookInfo::getCategoryId, bookPageRequest.getCategoryId());
        }

        if (bookPageRequest.getWorkDirection() != null) {
            wrapper.eq(BookInfo::getWorkDirection, bookPageRequest.getWorkDirection());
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BookInfoListVo createBook(BookCreateRequest request) {
        if (request == null || StringUtils.isBlank(request.getBookName())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "书名不能为空");
        }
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
        bookInfo.setWorkDirection(StringUtils.isNotBlank(request.getWorkDirection())
                ? request.getWorkDirection().trim() : "男频");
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

        // 只更新可编辑字段，避免覆盖统计/发布状态等只读列
        BookInfo update = new BookInfo();
        update.setId(bookInfo.getId());
        update.setBookName(bookName);
        update.setBookDesc(bookDesc);
        if (!workDirection.isEmpty()) {
            if (workDirection.length() > 20) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "作品方向不能超过 20 字");
            }
            update.setWorkDirection(workDirection);
        }
        update.setUpdateTime(new Date());
        ThrowsUtils.throwIf(!this.updateById(update), ErrorCode.SYSTEM_ERROR, "更新作品信息失败");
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
        update.setBookStatus(0);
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

    /** 删除等状态变更后的缓存清理：书目详情/目录缓存直接按 bookId 前缀清空（A3） */
    private void clearStatusChangeCaches(Long bookId) {
        try {
            var directoryKeys = redisTemplate.keys(CacheConsts.BOOK_CHAPTER_LIST_CACHE_KEY + ":" + bookId + ":*");
            if (directoryKeys != null && !directoryKeys.isEmpty()) {
                redisTemplate.delete(directoryKeys);
            }
        } catch (Exception e) {
            log.warn("清理作品目录缓存失败: bookId={}", bookId, e);
        }
    }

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
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR);
        // 同一用户 10 分钟内对同书只计一次访问（前端已按章去重，这里再兜底挡住接口直刷榜）
        Long currentUserId = userId != null && userId > 0 ? userId : UserStatusContext.getCurrentUserId();
        if (currentUserId != null && currentUserId > 0) {
            Boolean first = redisTemplate.opsForValue().setIfAbsent(
                    "read:count:" + currentUserId + ":" + bookId, "1", Duration.ofMinutes(10));
            if (Boolean.FALSE.equals(first)) {
                return;
            }
        }
        BookInfo bookInfo = this.getById(bookId);
        if (bookInfo == null) {
            return;
        }
        long visit = bookInfo.getVisitCount() == null ? 0L : bookInfo.getVisitCount();
        bookInfo.setVisitCount(visit + 1);
        this.updateById(bookInfo);
    }

    @Override
    public List<BookInfoListVo> queryRanking(int limit) {
        if (limit <= 0 || limit > 100) {
            limit = 20;
        }
        List<BookInfo> list = this.list(new LambdaQueryWrapper<BookInfo>()
                .orderByDesc(BookInfo::getVisitCount)
                .last("LIMIT " + limit));
        return list.stream().map(this::convertToVo).toList();
    }

    // ---------- 私有辅助 ----------

    /**
     * 解析作者：委托 AuthorInfoService 统一实现（无档案时按需创建）。
     */
    private AuthorInfo resolveAuthorInfo(Long userId, boolean createIfAbsent) {
        return authorInfoService.resolveByUserId(userId, createIfAbsent);
    }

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

    // 提取缓存 key 构建逻辑
    private String buildCacheKey(BookPageRequest request) {
        return String.format("%s:%s:%s:%s:%s",
                CacheConsts.REDIS_CACHE_PREFIX,
                request.getCategoryId() != null ? request.getCategoryId() : "all",
                request.getWorkDirection() != null ? request.getWorkDirection() : "all",
                request.getPageNum(),
                request.getPageSize());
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
