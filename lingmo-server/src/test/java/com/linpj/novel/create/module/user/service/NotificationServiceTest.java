package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.user.mapper.UserNotificationMapper;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.user.entity.UserNotification;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T7 通知服务：落库、按书找作者、本人列表与已读标记的用户隔离。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NotificationServiceTest {

    @Mock
    private UserNotificationMapper notificationMapper;
    @Mock
    private BookInfoMapper bookInfoMapper;
    @Mock
    private AuthorInfoMapper authorInfoMapper;

    private NotificationService service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                UserNotification.class);
    }

    @BeforeEach
    void setUp() {
        service = new NotificationService(notificationMapper, bookInfoMapper, authorInfoMapper);
    }

    @Test
    void 通知写入走独立新事务() throws NoSuchMethodException {
        // 终审 Important-1：PG 事务 aborted 后 catch 无效，写入必须 REQUIRES_NEW 与外层隔离
        var notify = NotificationService.class.getMethod("notify", Long.class, String.class, String.class, String.class, String.class);
        assertEquals(org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
                notify.getAnnotation(org.springframework.transaction.annotation.Transactional.class).propagation());
        var byAuthor = NotificationService.class.getMethod("notifyBookAuthor", Long.class, String.class, String.class, String.class, String.class);
        assertEquals(org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
                byAuthor.getAnnotation(org.springframework.transaction.annotation.Transactional.class).propagation());
    }

    @Test
    void notify落库未读行() {
        when(notificationMapper.insert(any(UserNotification.class))).thenReturn(1);

        service.notify(7L, "AUTHOR_QUESTION", "导演需要你的答复", "请确认主角动机", "/creation/6");

        ArgumentCaptor<UserNotification> captor = ArgumentCaptor.forClass(UserNotification.class);
        verify(notificationMapper, times(1)).insert(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals("AUTHOR_QUESTION", captor.getValue().getType());
        assertEquals("/creation/6", captor.getValue().getLink());
        assertEquals(0, captor.getValue().getIsRead());
    }

    @Test
    void notifyBookAuthor按书找作者用户并投递() {
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setAuthorId(3L);
        when(bookInfoMapper.selectById(6L)).thenReturn(book);
        AuthorInfo author = new AuthorInfo();
        author.setId(3L);
        author.setUserId(9L);
        when(authorInfoMapper.selectById(3L)).thenReturn(author);
        when(notificationMapper.insert(any(UserNotification.class))).thenReturn(1);

        service.notifyBookAuthor(6L, "RUN_ATTENTION", "整书任务需要处理", "导演回合已用尽", "/creation/6");

        ArgumentCaptor<UserNotification> captor = ArgumentCaptor.forClass(UserNotification.class);
        verify(notificationMapper, times(1)).insert(captor.capture());
        assertEquals(9L, captor.getValue().getUserId());
    }

    @Test
    void notifyBookAuthor找不到作者时静默跳过() {
        when(bookInfoMapper.selectById(6L)).thenReturn(null);

        service.notifyBookAuthor(6L, "RUN_ATTENTION", "标题", "内容", "/creation/6");

        verify(notificationMapper, never()).insert(any(UserNotification.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listMine只查本人行() {
        UserNotification row = new UserNotification();
        row.setId(1L);
        row.setUserId(7L);
        when(notificationMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

        var list = service.listMine(7L, 30);

        assertEquals(1, list.size());
        ArgumentCaptor<Wrapper<UserNotification>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(notificationMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertEquals(true, sql.contains("user_id"), sql);
    }

    @Test
    void markRead只更新本人行() {
        when(notificationMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        boolean ok = service.markRead(7L, 42L);

        assertEquals(true, ok);
        ArgumentCaptor<Wrapper<UserNotification>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(notificationMapper).update(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertEquals(true, sql.contains("user_id") && sql.contains("id"), sql);
    }
}
