package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.mapper.BookCommentMapper;
import com.linpj.novel.create.module.book.pojo.BookCommentAddRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookComment;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import com.linpj.novel.create.module.book.pojo.BookCommentVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookCommentService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/**
 * @author HL
 * @description 针对表【book_comment(书籍评论)】的数据库操作Service实现
 */
@Service
public class BookCommentServiceImpl extends ServiceImpl<BookCommentMapper, BookComment>
        implements BookCommentService {

    /** MAXCONTENTLENGTH */
    private static final int MAX_CONTENT_LENGTH = 1000;

    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 用户信息服务 */
    private final UserInfoService userInfoService;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    public BookCommentServiceImpl(BookInfoService bookInfoService, UserInfoService userInfoService,
                                  BookChapterService bookChapterService) {
        this.bookInfoService = bookInfoService;
        this.userInfoService = userInfoService;
        this.bookChapterService = bookChapterService;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BookCommentVo addComment(Long userId, Long bookId, BookCommentAddRequest request) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ThrowsUtils.throwIf(request == null || StringUtils.isBlank(request.getContent()),
                ErrorCode.PARAMS_ERROR, "评论内容不能为空");
        String content = request.getContent().trim();
        ThrowsUtils.throwIf(content.length() > MAX_CONTENT_LENGTH,
                ErrorCode.PARAMS_ERROR, "评论内容不能超过 1000 字");

        BookInfo book = bookInfoService.getById(bookId);
        ThrowsUtils.throwIf(book == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");

        Integer score = request.getScore();
        Long chapterId = request.getChapterId();
        if (chapterId != null) {
            ThrowsUtils.throwIf(score != null, ErrorCode.PARAMS_ERROR, "章节评论不能评分");
            BookChapter chapter = bookChapterService.getById(chapterId);
            ThrowsUtils.throwIf(chapter == null || !bookId.equals(chapter.getBookId()),
                    ErrorCode.PARAMS_ERROR, "章节不属于该作品");
        }
        if (score != null) {
            ThrowsUtils.throwIf(score < 1 || score > 5, ErrorCode.PARAMS_ERROR, "评分须为 1-5 星");
        }

        Date now = new Date();
        BookComment comment;
        if (score != null) {
            // 每用户每书至多一份评分：已有评分行则改为更新（部分唯一索引同语义兜底）
            BookComment existing = this.getOne(new LambdaQueryWrapper<BookComment>()
                    .eq(BookComment::getUserId, userId)
                    .eq(BookComment::getBookId, bookId)
                    .isNull(BookComment::getChapterId)
                    .isNotNull(BookComment::getScore)
                    .last("LIMIT 1"));
            if (existing != null) {
                existing.setContent(content);
                existing.setScore(score);
                existing.setUpdateTime(now);
                ThrowsUtils.throwIf(!this.updateById(existing), ErrorCode.SYSTEM_ERROR, "评分更新失败");
                comment = existing;
            } else {
                comment = newComment(userId, bookId, chapterId, content, score, now);
                ThrowsUtils.throwIf(!this.save(comment), ErrorCode.SYSTEM_ERROR, "评论发表失败");
            }
        } else {
            comment = newComment(userId, bookId, chapterId, content, null, now);
            ThrowsUtils.throwIf(!this.save(comment), ErrorCode.SYSTEM_ERROR, "评论发表失败");
        }

        refreshBookAggregates(bookId);
        return toVo(comment, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteComment(Long userId, Long commentId) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        ThrowsUtils.throwIf(commentId == null || commentId <= 0, ErrorCode.PARAMS_ERROR, "无效的评论ID");
        BookComment comment = this.getById(commentId);
        ThrowsUtils.throwIf(comment == null, ErrorCode.NOT_FOUND_ERROR, "评论不存在");
        ThrowsUtils.throwIf(!userId.equals(comment.getUserId()),
                ErrorCode.FORBIDDEN_ERROR, "只能删除自己的评论");
        ThrowsUtils.throwIf(!this.removeById(commentId), ErrorCode.SYSTEM_ERROR, "评论删除失败");
        refreshBookAggregates(comment.getBookId());
    }

    @Override
    public Page<BookCommentVo> listComments(Long bookId, Long chapterId, long pageNum, long pageSize, Long currentUserId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        // T20 游客可读列表的前提：匿名仅能看已发布（有可读章节）作品的评论，与详情守卫同口径；
        // 登录用户维持既有行为（作者可看自己未发布作品的评论区）。
        if (currentUserId == null) {
            BookInfo book = bookInfoService.getById(bookId);
            ThrowsUtils.throwIf(book == null || bookChapterService.listReadable(bookId).isEmpty(),
                    ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        }
        long pNum = Math.max(pageNum, 1);
        long pSize = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<BookComment> wrapper = new LambdaQueryWrapper<BookComment>()
                .eq(BookComment::getBookId, bookId)
                .orderByDesc(BookComment::getCreateTime);
        if (chapterId != null) {
            wrapper.eq(BookComment::getChapterId, chapterId);
        }
        Page<BookComment> result = this.page(new Page<>(pNum, pSize), wrapper);
        Page<BookCommentVo> page = new Page<>(pNum, pSize);
        page.setTotal(result.getTotal());
        page.setPages(result.getPages());
        page.setRecords(result.getRecords().stream().map(c -> toVo(c, currentUserId)).toList());
        return page;
    }

    /** 创建评论 */
    private BookComment newComment(Long userId, Long bookId, Long chapterId, String content, Integer score, Date now) {
        BookComment comment = new BookComment();
        comment.setUserId(userId);
        comment.setBookId(bookId);
        comment.setChapterId(chapterId);
        comment.setContent(content);
        comment.setScore(score);
        comment.setCreateTime(now);
        comment.setUpdateTime(now);
        return comment;
    }

    /** 重算作品聚合：commentCount=评论总数；score=整书评分均分×2（总分 10 制，真实评分=score/10），无评分时归零。 */
    private void refreshBookAggregates(Long bookId) {
        List<BookComment> all = this.list(new LambdaQueryWrapper<BookComment>()
                .eq(BookComment::getBookId, bookId));
        long scoreSum = 0;
        long scoreCount = 0;
        for (BookComment comment : all) {
            if (comment.getScore() != null && comment.getChapterId() == null) {
                scoreSum += comment.getScore();
                scoreCount++;
            }
        }
        int score = scoreCount == 0 ? 0 : (int) Math.round((double) scoreSum / scoreCount * 2.0);
        BookInfo patch = new BookInfo();
        patch.setId(bookId);
        patch.setScore(score);
        patch.setCommentCount(all.size());
        bookInfoService.updateById(patch);
    }

    /** 转换为VO */
    private BookCommentVo toVo(BookComment comment, Long currentUserId) {
        BookCommentVo vo = new BookCommentVo();
        vo.setId(comment.getId());
        vo.setUserId(comment.getUserId());
        UserInfo author = comment.getUserId() == null ? null : userInfoService.getById(comment.getUserId());
        vo.setAuthorName(author == null ? "佚名"
                : StringUtils.isNotBlank(author.getNickName()) ? author.getNickName() : author.getUsername());
        vo.setBookId(comment.getBookId());
        vo.setChapterId(comment.getChapterId());
        vo.setContent(comment.getContent());
        vo.setScore(comment.getScore());
        vo.setCreateTime(comment.getCreateTime());
        vo.setMine(currentUserId != null && currentUserId.equals(comment.getUserId()));
        return vo;
    }
}
