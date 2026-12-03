package com.linpj.novel.create.service.impl;

import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.entity.AuthorInfo;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;
import com.linpj.novel.create.service.AuthorInfoService;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookContentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookInfoServiceImplTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private AuthorInfoService authorInfoService;

    @Mock
    private BookChapterService bookChapterService;

    @Mock
    private BookContentService bookContentService;

    private BookInfoServiceImpl service;

    @BeforeEach
    void setUp() {
        UserStatusContext.set("userId", 7L);
        service = spy(new BookInfoServiceImpl(redisTemplate, authorInfoService,
                bookChapterService, bookContentService));
    }

    @AfterEach
    void clearUser() {
        UserStatusContext.clear();
    }

    @Test
    void rejectsCreatingBookUnderAnotherAuthorsIdentity() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(8L);
        when(authorInfoService.getById(5L)).thenReturn(author);
        doReturn(true).when(service).save(any(BookInfo.class));
        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("新作品");
        request.setAuthorId(5L);

        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.createBook(request)).getCode());
        verify(service, org.mockito.Mockito.never()).save(any(BookInfo.class));
    }

    @Test
    void 作品方向为空时按男频兜底() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(7L);
        author.setPenName("123");
        when(authorInfoService.getById(5L)).thenReturn(author);
        doReturn(true).when(service).save(any(BookInfo.class));

        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("邀请码修复验证");
        request.setAuthorId(5L);
        request.setWorkDirection(null);

        BookInfoListVo result = service.createBook(request);

        assertEquals("男频", result.getWorkDirection());
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).save(captor.capture());
        assertEquals("男频", captor.getValue().getWorkDirection());
    }
}
