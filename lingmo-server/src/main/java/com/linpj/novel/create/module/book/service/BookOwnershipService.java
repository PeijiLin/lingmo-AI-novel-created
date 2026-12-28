package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import org.springframework.stereotype.Service;

/** Private creation resources are authorized against persisted ownership, never request author IDs. */
@Service
public class BookOwnershipService {
    /** 书籍 */
    private final BookInfoMapper books;
    /** 作者 */
    private final AuthorInfoMapper authors;
    /** 章节 */
    private final CreateBookMapper chapters;

    public BookOwnershipService(BookInfoMapper books, AuthorInfoMapper authors, CreateBookMapper chapters) {
        this.books = books;
        this.authors = authors;
        this.chapters = chapters;
    }

    /** 确保自有书籍 */
    public BookInfo requireOwnedBook(Long bookId) {
        return requireOwnedBook(bookId, requireCurrentUser());
    }

    /** 双参版（T20）：公开路径上用户来自可选令牌解析而非拦截器上下文时使用。 */
    public BookInfo requireOwnedBook(Long bookId, Long userId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        BookInfo book = books.selectById(bookId);
        ThrowsUtils.throwIf(book == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        AuthorInfo author = book.getAuthorId() == null ? null : authors.selectById(book.getAuthorId());
        ThrowsUtils.throwIf(author == null || !userId.equals(author.getUserId()),
                ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容");
        return book;
    }

    /** 确保自有章节 */
    public CreateBook requireOwnedChapter(Long chapterId) {
        ThrowsUtils.throwIf(chapterId == null || chapterId <= 0, ErrorCode.PARAMS_ERROR, "无效的章节ID");
        requireCurrentUser();
        CreateBook chapter = chapters.selectById(chapterId);
        ThrowsUtils.throwIf(chapter == null, ErrorCode.NOT_FOUND_ERROR, "章节不存在");
        requireOwnedBook(chapter.getBookId());
        return chapter;
    }

    /** 确保章节书籍 */
    public void requireChapterInBook(Long bookId, Long chapterId) {
        CreateBook chapter = requireOwnedChapter(chapterId);
        ThrowsUtils.throwIf(!chapter.getBookId().equals(bookId), ErrorCode.FORBIDDEN_ERROR,
                "章节不属于当前作品");
    }

    /**
     * 非抛出版归属判断：当前登录用户是否为该书作者。
     * 未登录、书不存在或非作者一律返回 false（详情页等公开读场景用于决定作者专属入口是否展示）。
     */
    public boolean isOwnedBook(Long bookId) {
        return isOwnedBook(bookId, UserStatusContext.getCurrentUserId());
    }

    /**
     * 同上，但由调用方显式传入用户：公开读端点（拦截器不设上下文）在控制器里从 Bearer 解析后传入。
     * userId 为 null（游客/令牌无效）时返回 false。
     */
    public boolean isOwnedBook(Long bookId, Long userId) {
        if (bookId == null || bookId <= 0) {
            return false;
        }
        if (userId == null || userId <= 0) {
            return false;
        }
        BookInfo book = books.selectById(bookId);
        if (book == null || book.getAuthorId() == null) {
            return false;
        }
        AuthorInfo author = authors.selectById(book.getAuthorId());
        return author != null && userId.equals(author.getUserId());
    }

    /** 确保当前用户 */
    public Long requireCurrentUser() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }
}
