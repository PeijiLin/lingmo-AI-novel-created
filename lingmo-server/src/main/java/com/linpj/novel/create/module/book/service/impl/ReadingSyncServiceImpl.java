package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.mapper.UserAnnotationMapper;
import com.linpj.novel.create.module.book.mapper.UserReadProgressMapper;
import com.linpj.novel.create.module.book.pojo.AnnotationUpsertRequest;
import com.linpj.novel.create.module.book.pojo.ReadProgressPutRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.UserAnnotation;
import com.linpj.novel.create.module.book.pojo.UserReadProgress;
import com.linpj.novel.create.module.book.pojo.AnnotationVo;
import com.linpj.novel.create.module.book.pojo.MyProgressVo;
import com.linpj.novel.create.module.book.pojo.ReadProgressVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.ReadingSyncService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/**
 * @author HL
 * @description 阅读进度/批注上云服务实现（C4，双表独立 Mapper，不走单表 IService）
 */
@Service
public class ReadingSyncServiceImpl implements ReadingSyncService {

    /** MAXQUOTELENGTH */
    private static final int MAX_QUOTE_LENGTH = 500;
    /** MAXNOTELENGTH */
    private static final int MAX_NOTE_LENGTH = 500;
    /** MAXCLIENTIDLENGTH */
    private static final int MAX_CLIENT_ID_LENGTH = 64;

    /** 进度映射器 */
    private final UserReadProgressMapper progressMapper;
    /** 注解映射器 */
    private final UserAnnotationMapper annotationMapper;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    public ReadingSyncServiceImpl(UserReadProgressMapper progressMapper, UserAnnotationMapper annotationMapper,
                                  BookInfoService bookInfoService, BookChapterService bookChapterService) {
        this.progressMapper = progressMapper;
        this.annotationMapper = annotationMapper;
        this.bookInfoService = bookInfoService;
        this.bookChapterService = bookChapterService;
    }

    /** 确保用户书籍 */
    private void requireUserAndBook(Long userId, Long bookId) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ThrowsUtils.throwIf(bookInfoService.getById(bookId) == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
    }

    @Override
    public ReadProgressVo getProgress(Long userId, Long bookId) {
        requireUserAndBook(userId, bookId);
        UserReadProgress row = progressMapper.selectOne(progressQuery(userId, bookId));
        if (row == null) {
            return null;
        }
        ReadProgressVo vo = new ReadProgressVo();
        vo.setBookId(row.getBookId());
        vo.setChapterId(row.getChapterId());
        vo.setScrollY(row.getScrollY());
        vo.setFinishedAt(row.getFinishedAt() == null ? null : row.getFinishedAt().getTime());
        vo.setUpdatedAt(row.getUpdateTime() == null ? null : row.getUpdateTime().getTime());
        return vo;
    }

    @Override
    public List<MyProgressVo> listMyProgress(Long userId) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        List<UserReadProgress> rows = progressMapper.selectList(new LambdaQueryWrapper<UserReadProgress>()
                .eq(UserReadProgress::getUserId, userId)
                .orderByDesc(UserReadProgress::getUpdateTime));
        List<MyProgressVo> result = new java.util.ArrayList<>();
        for (UserReadProgress row : rows) {
            BookInfo book = row.getBookId() == null ? null : bookInfoService.getById(row.getBookId());
            // 已删/不存在的书籍在"继续阅读"里消失（进度行保留，恢复书籍后自然复现）
            if (book == null || Integer.valueOf(1).equals(book.getIsDeleted())) {
                continue;
            }
            MyProgressVo vo = new MyProgressVo();
            vo.setBookId(row.getBookId());
            vo.setBookName(book.getBookName());
            vo.setPicUrl(book.getPicUrl());
            vo.setAuthorName(book.getAuthorName());
            vo.setChapterId(row.getChapterId());
            BookChapter chapter = row.getChapterId() == null ? null : bookChapterService.getById(row.getChapterId());
            if (chapter != null) {
                vo.setChapterName(chapter.getChapterName());
                vo.setChapterNum(chapter.getChapterNum());
            }
            vo.setFinishedAt(row.getFinishedAt() == null ? null : row.getFinishedAt().getTime());
            vo.setUpdatedAt(row.getUpdateTime() == null ? null : row.getUpdateTime().getTime());
            result.add(vo);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveProgress(Long userId, Long bookId, ReadProgressPutRequest request) {
        requireUserAndBook(userId, bookId);
        ThrowsUtils.throwIf(request == null || request.getChapterId() == null || request.getChapterId() <= 0,
                ErrorCode.PARAMS_ERROR, "进度章节不能为空");
        long scrollY = request.getScrollY() == null ? 0L : request.getScrollY();
        ThrowsUtils.throwIf(scrollY < 0, ErrorCode.PARAMS_ERROR, "滚动位置不能为负");
        BookChapter chapter = bookChapterService.getById(request.getChapterId());
        ThrowsUtils.throwIf(chapter == null || !bookId.equals(chapter.getBookId()),
                ErrorCode.PARAMS_ERROR, "章节不属于该作品");

        Date now = new Date();
        UserReadProgress existing = progressMapper.selectOne(progressQuery(userId, bookId));
        if (existing == null) {
            UserReadProgress row = new UserReadProgress();
            row.setUserId(userId);
            row.setBookId(bookId);
            row.setChapterId(request.getChapterId());
            row.setScrollY(scrollY);
            row.setFinishedAt(Boolean.TRUE.equals(request.getFinished()) ? now : null);
            row.setCreateTime(now);
            row.setUpdateTime(now);
            ThrowsUtils.throwIf(progressMapper.insert(row) != 1, ErrorCode.SYSTEM_ERROR, "进度保存失败");
        } else {
            existing.setChapterId(request.getChapterId());
            existing.setScrollY(scrollY);
            if (Boolean.TRUE.equals(request.getFinished()) && existing.getFinishedAt() == null) {
                existing.setFinishedAt(now);
            }
            existing.setUpdateTime(now);
            ThrowsUtils.throwIf(progressMapper.updateById(existing) != 1, ErrorCode.SYSTEM_ERROR, "进度保存失败");
        }
    }

    @Override
    public List<AnnotationVo> listAnnotations(Long userId, Long bookId) {
        requireUserAndBook(userId, bookId);
        List<UserAnnotation> rows = annotationMapper.selectList(new LambdaQueryWrapper<UserAnnotation>()
                .eq(UserAnnotation::getUserId, userId)
                .eq(UserAnnotation::getBookId, bookId)
                .orderByAsc(UserAnnotation::getCreateTime));
        return rows.stream().map(row -> {
            AnnotationVo vo = new AnnotationVo();
            vo.setClientId(row.getClientId());
            vo.setBookId(row.getBookId());
            vo.setChapterId(row.getChapterId());
            vo.setQuote(row.getQuote());
            vo.setNote(row.getNote());
            vo.setCreatedAt(row.getCreateTime() == null ? 0L : row.getCreateTime().getTime());
            return vo;
        }).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void upsertAnnotation(Long userId, Long bookId, AnnotationUpsertRequest request) {
        requireUserAndBook(userId, bookId);
        ThrowsUtils.throwIf(request == null || StringUtils.isBlank(request.getClientId()),
                ErrorCode.PARAMS_ERROR, "批注标识不能为空");
        String clientId = request.getClientId().trim();
        ThrowsUtils.throwIf(clientId.length() > MAX_CLIENT_ID_LENGTH,
                ErrorCode.PARAMS_ERROR, "批注标识过长");
        ThrowsUtils.throwIf(StringUtils.isBlank(request.getQuote()),
                ErrorCode.PARAMS_ERROR, "批注引文不能为空");
        String quote = request.getQuote().trim();
        ThrowsUtils.throwIf(quote.length() > MAX_QUOTE_LENGTH,
                ErrorCode.PARAMS_ERROR, "批注引文不能超过 500 字");
        String note = request.getNote() == null ? "" : request.getNote().trim();
        ThrowsUtils.throwIf(note.length() > MAX_NOTE_LENGTH,
                ErrorCode.PARAMS_ERROR, "批注内容不能超过 500 字");
        ThrowsUtils.throwIf(request.getChapterId() == null || request.getChapterId() <= 0,
                ErrorCode.PARAMS_ERROR, "批注章节不能为空");
        BookChapter chapter = bookChapterService.getById(request.getChapterId());
        ThrowsUtils.throwIf(chapter == null || !bookId.equals(chapter.getBookId()),
                ErrorCode.PARAMS_ERROR, "章节不属于该作品");

        Date now = new Date();
        UserAnnotation existing = annotationMapper.selectOne(new LambdaQueryWrapper<UserAnnotation>()
                .eq(UserAnnotation::getUserId, userId)
                .eq(UserAnnotation::getClientId, clientId)
                .last("LIMIT 1"));
        if (existing == null) {
            UserAnnotation row = new UserAnnotation();
            row.setUserId(userId);
            row.setClientId(clientId);
            row.setBookId(bookId);
            row.setChapterId(request.getChapterId());
            row.setQuote(quote);
            row.setNote(note);
            row.setCreateTime(now);
            row.setUpdateTime(now);
            ThrowsUtils.throwIf(annotationMapper.insert(row) != 1, ErrorCode.SYSTEM_ERROR, "批注同步失败");
        } else {
            existing.setBookId(bookId);
            existing.setChapterId(request.getChapterId());
            existing.setQuote(quote);
            existing.setNote(note);
            existing.setUpdateTime(now);
            ThrowsUtils.throwIf(annotationMapper.updateById(existing) != 1, ErrorCode.SYSTEM_ERROR, "批注同步失败");
        }
    }

    @Override
    public void deleteAnnotation(Long userId, Long bookId, String clientId) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ThrowsUtils.throwIf(StringUtils.isBlank(clientId), ErrorCode.PARAMS_ERROR, "批注标识不能为空");
        annotationMapper.delete(new LambdaQueryWrapper<UserAnnotation>()
                .eq(UserAnnotation::getUserId, userId)
                .eq(UserAnnotation::getBookId, bookId)
                .eq(UserAnnotation::getClientId, clientId.trim()));
    }

    /** 进度查询 */
    private LambdaQueryWrapper<UserReadProgress> progressQuery(Long userId, Long bookId) {
        return new LambdaQueryWrapper<UserReadProgress>()
                .eq(UserReadProgress::getUserId, userId)
                .eq(UserReadProgress::getBookId, bookId)
                .last("LIMIT 1");
    }
}
