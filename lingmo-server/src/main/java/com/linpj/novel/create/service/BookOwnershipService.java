package com.linpj.novel.create.service;

import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.AuthorInfoMapper;
import com.linpj.novel.create.mapper.novel.BookInfoMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.entity.AuthorInfo;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import org.springframework.stereotype.Service;

/** Private creation resources are authorized against persisted ownership, never request author IDs. */
@Service
public class BookOwnershipService {
    private final BookInfoMapper books;
    private final AuthorInfoMapper authors;
    private final CreateBookMapper chapters;

    public BookOwnershipService(BookInfoMapper books, AuthorInfoMapper authors, CreateBookMapper chapters) {
        this.books = books;
        this.authors = authors;
        this.chapters = chapters;
    }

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

    public CreateBook requireOwnedChapter(Long chapterId) {
        ThrowsUtils.throwIf(chapterId == null || chapterId <= 0, ErrorCode.PARAMS_ERROR, "无效的章节ID");
        requireCurrentUser();
        CreateBook chapter = chapters.selectById(chapterId);
        ThrowsUtils.throwIf(chapter == null, ErrorCode.NOT_FOUND_ERROR, "章节不存在");
        requireOwnedBook(chapter.getBookId());
        return chapter;
    }

    public void requireChapterInBook(Long bookId, Long chapterId) {
        CreateBook chapter = requireOwnedChapter(chapterId);
        ThrowsUtils.throwIf(!chapter.getBookId().equals(bookId), ErrorCode.FORBIDDEN_ERROR,
                "章节不属于当前作品");
    }

    public Long requireCurrentUser() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }
}
