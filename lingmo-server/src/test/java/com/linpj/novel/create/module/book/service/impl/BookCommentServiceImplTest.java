package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.dto.BookCommentAddRequest;
import com.linpj.novel.create.module.book.entity.BookChapter;
import com.linpj.novel.create.module.book.entity.BookComment;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.user.entity.UserInfo;
import com.linpj.novel.create.module.book.vo.BookCommentVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** C2 评论+评分服务测试：归属、校验、评分聚合与唯一性（每用户每书一份评分）。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookCommentServiceImplTest {

    @Mock
    private BookInfoService bookInfoService;
    @Mock
    private UserInfoService userInfoService;
    @Mock
    private BookChapterService bookChapterService;

    private BookCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new BookCommentServiceImpl(bookInfoService, userInfoService, bookChapterService));
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setBookName("雾港夜行");
        when(bookInfoService.getById(6L)).thenReturn(book);
        UserInfo alice = new UserInfo();
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setNickName("阿丽丝");
        when(userInfoService.getById(7L)).thenReturn(alice);
        doReturn(true).when(service).save(any(BookComment.class));
        doReturn(true).when(service).updateById(any(BookComment.class));
        doReturn(true).when(service).removeById(any(java.io.Serializable.class));
        doReturn(true).when(bookInfoService).updateById(any(BookInfo.class));
        doReturn(List.of()).when(service).list(any(Wrapper.class));
        doReturn(null).when(service).getOne(any(LambdaQueryWrapper.class));
    }

    private BookCommentAddRequest request(String content) {
        BookCommentAddRequest request = new BookCommentAddRequest();
        request.setContent(content);
        return request;
    }

    private BookComment comment(long id, long userId, Integer score) {
        BookComment comment = new BookComment();
        comment.setId(id);
        comment.setUserId(userId);
        comment.setBookId(6L);
        comment.setContent("旧评论");
        comment.setScore(score);
        return comment;
    }

    @Test
    void 发表整书评论内容trim后落库并回填作者名与评论数() {
        BookCommentVo vo = service.addComment(7L, 6L, request("  写得很棒  "));

        ArgumentCaptor<BookComment> captor = ArgumentCaptor.forClass(BookComment.class);
        verify(service).save(captor.capture());
        assertEquals("写得很棒", captor.getValue().getContent());
        assertEquals(7L, vo.getUserId());
        assertEquals("阿丽丝", vo.getAuthorName());
        assertEquals(true, vo.getMine());
        // 评论数联动：聚合列表为空时 commentCount 回写 0（新评论应计入由 list 返回集决定）
        ArgumentCaptor<BookInfo> bookCaptor = ArgumentCaptor.forClass(BookInfo.class);
        verify(bookInfoService).updateById(bookCaptor.capture());
        assertEquals(0, bookCaptor.getValue().getCommentCount());
    }

    @Test
    void 评分落库后聚合score为均分乘二且评论数联动() {
        doReturn(List.of(comment(1L, 7L, 5), comment(2L, 8L, 3)))
                .when(service).list(any(Wrapper.class));

        BookCommentAddRequest request = request("值得一读");
        request.setScore(5);
        service.addComment(7L, 6L, request);

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(bookInfoService).updateById(captor.capture());
        assertEquals(8, captor.getValue().getScore()); // (5+3)/2 * 2 = 8（总分 10 制）
        assertEquals(2, captor.getValue().getCommentCount());
    }

    @Test
    void 重复评分改为更新原评分行不新增() {
        BookComment existing = comment(9L, 7L, 2);
        doReturn(existing).when(service).getOne(any(LambdaQueryWrapper.class));
        doReturn(List.of(existing)).when(service).list(any(Wrapper.class));

        BookCommentAddRequest request = request("改主意了");
        request.setScore(4);
        BookCommentVo vo = service.addComment(7L, 6L, request);

        verify(service, never()).save(any(BookComment.class));
        ArgumentCaptor<BookComment> captor = ArgumentCaptor.forClass(BookComment.class);
        verify(service).updateById(captor.capture());
        assertEquals(9L, captor.getValue().getId());
        assertEquals(4, captor.getValue().getScore());
        assertEquals(4, vo.getScore());
    }

    @Test
    void 空内容与超长内容被拒() {
        assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, request("   ")));
        assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, request("字".repeat(1001))));
        verify(service, never()).save(any(BookComment.class));
    }

    @Test
    void 评分越界与章节评论带评分被拒() {
        BookCommentAddRequest zero = request("内容");
        zero.setScore(0);
        assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, zero));

        BookCommentAddRequest six = request("内容");
        six.setScore(6);
        assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, six));

        BookChapter chapter = new BookChapter();
        chapter.setId(31L);
        chapter.setBookId(6L);
        when(bookChapterService.getById(31L)).thenReturn(chapter);
        BookCommentAddRequest chapterScore = request("章评");
        chapterScore.setChapterId(31L);
        chapterScore.setScore(5);
        assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, chapterScore));
        verify(service, never()).save(any(BookComment.class));
    }

    @Test
    void 章节不属于该书被拒() {
        BookChapter chapter = new BookChapter();
        chapter.setId(31L);
        chapter.setBookId(99L);
        when(bookChapterService.getById(31L)).thenReturn(chapter);

        BookCommentAddRequest request = request("章评");
        request.setChapterId(31L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, request));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(service, never()).save(any(BookComment.class));
    }

    @Test
    void 作品不存在被拒() {
        when(bookInfoService.getById(6L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class, () -> service.addComment(7L, 6L, request("内容")));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
        verify(service, never()).save(any(BookComment.class));
    }

    @Test
    void 删除自己的评论成功且评分评论删除后重算聚合() {
        BookComment mine = comment(3L, 7L, 5);
        doReturn(mine).when(service).getById(3L);
        doReturn(List.of(comment(4L, 8L, 3))).when(service).list(any(Wrapper.class));

        service.deleteComment(7L, 3L);

        verify(service).removeById(3L);
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(bookInfoService).updateById(captor.capture());
        assertEquals(6, captor.getValue().getScore());
        assertEquals(1, captor.getValue().getCommentCount());
    }

    @Test
    void 删除他人评论被拒403且不触达删除() {
        doReturn(comment(3L, 8L, null)).when(service).getById(3L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.deleteComment(7L, 3L));

        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(), error.getCode());
        verify(service, never()).removeById(any(java.io.Serializable.class));
    }

    @Test
    void 列表回填作者名并标注mine() {
        Page<BookComment> page = new Page<>(1, 20);
        page.setTotal(2);
        page.setRecords(List.of(comment(1L, 7L, null), comment(2L, 8L, null)));
        doReturn(page).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));
        UserInfo bob = new UserInfo();
        bob.setId(8L);
        bob.setUsername("bob");
        when(userInfoService.getById(8L)).thenReturn(bob);

        Page<BookCommentVo> result = service.listComments(6L, null, 1, 20, 7L);

        assertEquals(2, result.getTotal());
        assertEquals("阿丽丝", result.getRecords().get(0).getAuthorName());
        assertTrue(result.getRecords().get(0).getMine());
        assertFalse(result.getRecords().get(1).getMine());
        assertEquals("bob", result.getRecords().get(1).getAuthorName());
    }

    @Test
    void 游客看已发布作品评论正常返回() {
        when(bookChapterService.listReadable(6L)).thenReturn(List.of(new BookChapter()));
        Page<BookComment> page = new Page<>(1, 20);
        page.setTotal(1);
        page.setRecords(List.of(comment(1L, 7L, null)));
        doReturn(page).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        Page<BookCommentVo> result = service.listComments(6L, null, 1, 20, null);

        assertEquals(1, result.getTotal());
        assertFalse(result.getRecords().get(0).getMine());
    }

    @Test
    void 游客看未发布作品评论被拒404() {
        when(bookChapterService.listReadable(6L)).thenReturn(List.of());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.listComments(6L, null, 1, 20, null));

        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
    }
}
