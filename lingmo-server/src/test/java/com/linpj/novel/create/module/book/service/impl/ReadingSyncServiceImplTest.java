package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.mapper.UserAnnotationMapper;
import com.linpj.novel.create.module.book.mapper.UserReadProgressMapper;
import com.linpj.novel.create.module.book.dto.AnnotationUpsertRequest;
import com.linpj.novel.create.module.book.dto.ReadProgressPutRequest;
import com.linpj.novel.create.module.book.entity.BookChapter;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.UserAnnotation;
import com.linpj.novel.create.module.book.entity.UserReadProgress;
import com.linpj.novel.create.module.book.vo.AnnotationVo;
import com.linpj.novel.create.module.book.vo.ReadProgressVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** C4 阅读进度/批注上云服务测试：upsert 语义、finished 保留、用户隔离与参数校验。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReadingSyncServiceImplTest {

    @Mock
    private UserReadProgressMapper progressMapper;
    @Mock
    private UserAnnotationMapper annotationMapper;
    @Mock
    private BookInfoService bookInfoService;
    @Mock
    private BookChapterService bookChapterService;

    private ReadingSyncServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                UserAnnotation.class);
    }

    @BeforeEach
    void setUp() {
        service = new ReadingSyncServiceImpl(progressMapper, annotationMapper, bookInfoService, bookChapterService);
        BookInfo book = new BookInfo();
        book.setId(6L);
        when(bookInfoService.getById(6L)).thenReturn(book);
        BookChapter chapter = new BookChapter();
        chapter.setId(31L);
        chapter.setBookId(6L);
        when(bookChapterService.getById(31L)).thenReturn(chapter);
        when(progressMapper.insert(any(UserReadProgress.class))).thenReturn(1);
        when(progressMapper.updateById(any(UserReadProgress.class))).thenReturn(1);
        when(annotationMapper.insert(any(UserAnnotation.class))).thenReturn(1);
        when(annotationMapper.updateById(any(UserAnnotation.class))).thenReturn(1);
        when(annotationMapper.delete(any(Wrapper.class))).thenReturn(1);
    }

    private ReadProgressPutRequest put(long chapterId, long scrollY) {
        ReadProgressPutRequest request = new ReadProgressPutRequest();
        request.setChapterId(chapterId);
        request.setScrollY(scrollY);
        return request;
    }

    @Test
    void 无云端进度时保存为新增行() {
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        service.saveProgress(7L, 6L, put(31L, 120L));

        ArgumentCaptor<UserReadProgress> captor = ArgumentCaptor.forClass(UserReadProgress.class);
        verify(progressMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals(31L, captor.getValue().getChapterId());
        assertEquals(120L, captor.getValue().getScrollY());
        assertNull(captor.getValue().getFinishedAt());
    }

    @Test
    void 已有云端进度时更新同一行且finished已盖章不回退() {
        UserReadProgress existing = new UserReadProgress();
        existing.setId(9L);
        existing.setUserId(7L);
        existing.setBookId(6L);
        existing.setChapterId(30L);
        existing.setScrollY(10L);
        java.util.Date finishedAt = new java.util.Date(1_700_000_000_000L);
        existing.setFinishedAt(finishedAt);
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);

        service.saveProgress(7L, 6L, put(31L, 999L));

        ArgumentCaptor<UserReadProgress> captor = ArgumentCaptor.forClass(UserReadProgress.class);
        verify(progressMapper).updateById(captor.capture());
        assertEquals(9L, captor.getValue().getId());
        assertEquals(31L, captor.getValue().getChapterId());
        assertEquals(finishedAt, captor.getValue().getFinishedAt());
    }

    @Test
    void finished为true时盖章() {
        UserReadProgress existing = new UserReadProgress();
        existing.setId(9L);
        existing.setUserId(7L);
        existing.setBookId(6L);
        existing.setChapterId(31L);
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);
        ReadProgressPutRequest request = put(31L, 500L);
        request.setFinished(true);

        service.saveProgress(7L, 6L, request);

        ArgumentCaptor<UserReadProgress> captor = ArgumentCaptor.forClass(UserReadProgress.class);
        verify(progressMapper).updateById(captor.capture());
        assertNotNull(captor.getValue().getFinishedAt());
    }

    @Test
    void 章节不属于该书与负滚动被拒() {
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        BookChapter other = new BookChapter();
        other.setId(32L);
        other.setBookId(99L);
        when(bookChapterService.getById(32L)).thenReturn(other);

        assertThrows(BusinessException.class, () -> service.saveProgress(7L, 6L, put(32L, 10L)));
        assertThrows(BusinessException.class, () -> service.saveProgress(7L, 6L, put(31L, -5L)));
        verify(progressMapper, never()).insert(any(UserReadProgress.class));
    }

    @Test
    void 读取云端进度无记录时返回null() {
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        assertNull(service.getProgress(7L, 6L));
    }

    @Test
    void 读取云端进度有记录时回填字段() {
        UserReadProgress row = new UserReadProgress();
        row.setUserId(7L);
        row.setBookId(6L);
        row.setChapterId(31L);
        row.setScrollY(240L);
        row.setFinishedAt(new java.util.Date(1_700_000_000_000L));
        row.setUpdateTime(new java.util.Date(1_700_000_100_000L));
        when(progressMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(row);

        ReadProgressVo vo = service.getProgress(7L, 6L);

        assertEquals(31L, vo.getChapterId());
        assertEquals(240L, vo.getScrollY());
        assertEquals(1_700_000_000_000L, vo.getFinishedAt());
        assertEquals(1_700_000_100_000L, vo.getUpdatedAt());
    }

    private AnnotationUpsertRequest annotation(String clientId) {
        AnnotationUpsertRequest request = new AnnotationUpsertRequest();
        request.setClientId(clientId);
        request.setChapterId(31L);
        request.setQuote("雾起之时");
        request.setNote("伏笔");
        return request;
    }

    @Test
    void 批注首次同步新增同clientId重复同步幂等更新() {
        when(annotationMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        service.upsertAnnotation(7L, 6L, annotation("uuid-1"));
        ArgumentCaptor<UserAnnotation> captor = ArgumentCaptor.forClass(UserAnnotation.class);
        verify(annotationMapper).insert(captor.capture());
        assertEquals("uuid-1", captor.getValue().getClientId());
        assertEquals("伏笔", captor.getValue().getNote());

        UserAnnotation existing = new UserAnnotation();
        existing.setId(4L);
        existing.setClientId("uuid-1");
        when(annotationMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);
        AnnotationUpsertRequest again = annotation("uuid-1");
        again.setNote("改判：非伏笔");
        service.upsertAnnotation(7L, 6L, again);
        ArgumentCaptor<UserAnnotation> upd = ArgumentCaptor.forClass(UserAnnotation.class);
        verify(annotationMapper).updateById(upd.capture());
        assertEquals(4L, upd.getValue().getId());
        assertEquals("改判：非伏笔", upd.getValue().getNote());
    }

    @Test
    void 批注参数校验空clientId与空引文被拒() {
        assertThrows(BusinessException.class, () -> service.upsertAnnotation(7L, 6L, annotation(" ")));
        AnnotationUpsertRequest noQuote = annotation("uuid-2");
        noQuote.setQuote(" ");
        assertThrows(BusinessException.class, () -> service.upsertAnnotation(7L, 6L, noQuote));
        verify(annotationMapper, never()).insert(any(UserAnnotation.class));
    }

    @Test
    void 批注列表返回本人本删除按user与clientId限定() {
        UserAnnotation row = new UserAnnotation();
        row.setClientId("uuid-1");
        row.setBookId(6L);
        row.setChapterId(31L);
        row.setQuote("雾起之时");
        row.setNote("伏笔");
        row.setCreateTime(new java.util.Date(1_700_000_000_000L));
        when(annotationMapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

        List<AnnotationVo> list = service.listAnnotations(7L, 6L);

        assertEquals(1, list.size());
        assertEquals("uuid-1", list.get(0).getClientId());
        assertEquals(1_700_000_000_000L, list.get(0).getCreatedAt());

        service.deleteAnnotation(7L, 6L, "uuid-1");
        ArgumentCaptor<Wrapper<UserAnnotation>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(annotationMapper).delete(captor.capture());
        @SuppressWarnings("unchecked")
        LambdaQueryWrapper<UserAnnotation> wrapper =
                (LambdaQueryWrapper<UserAnnotation>) captor.getValue();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("user_id") && sql.contains("client_id"), sql);
        assertTrue(wrapper.getParamNameValuePairs().values().stream().anyMatch(v -> "7".equals(String.valueOf(v))),
                wrapper.getParamNameValuePairs().toString());
        assertTrue(wrapper.getParamNameValuePairs().values().stream().anyMatch(v -> "uuid-1".equals(String.valueOf(v))));
    }

    @Test
    void 进度读取用户未登录被拒() {
        BusinessException error = assertThrows(BusinessException.class, () -> service.getProgress(null, 6L));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
    }

    private UserReadProgress progressRow(long userId, long bookId, long chapterId, long updatedAt) {
        UserReadProgress row = new UserReadProgress();
        row.setUserId(userId);
        row.setBookId(bookId);
        row.setChapterId(chapterId);
        row.setUpdateTime(new java.util.Date(updatedAt));
        return row;
    }

    @Test
    void 我的进度列表回填书名与章节名并跳过已删书() {
        BookInfo book6 = new BookInfo();
        book6.setId(6L);
        book6.setBookName("雾中灯塔");
        book6.setAuthorName("qa_novel");
        book6.setIsDeleted(0);
        when(bookInfoService.getById(6L)).thenReturn(book6);
        BookChapter chapter31 = new BookChapter();
        chapter31.setId(31L);
        chapter31.setBookId(6L);
        chapter31.setChapterNum(2);
        chapter31.setChapterName("雾里的名字");
        when(bookChapterService.getById(31L)).thenReturn(chapter31);

        BookInfo deleted = new BookInfo();
        deleted.setId(9L);
        deleted.setBookName("已删书");
        deleted.setIsDeleted(1);
        when(bookInfoService.getById(9L)).thenReturn(deleted);

        // selectList 由 DB 按 update_time 倒序返回（wrapper 保证），此处按序喂入
        when(progressMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                progressRow(7L, 6L, 31L, 1_700_000_200_000L),
                progressRow(7L, 9L, 91L, 1_700_000_100_000L)));

        var list = service.listMyProgress(7L);

        assertEquals(1, list.size());
        assertEquals(6L, list.get(0).getBookId());
        assertEquals("雾中灯塔", list.get(0).getBookName());
        assertEquals("雾里的名字", list.get(0).getChapterName());
        assertEquals(2, list.get(0).getChapterNum());
        assertEquals(1_700_000_200_000L, list.get(0).getUpdatedAt());
    }

    @Test
    void 我的进度列表无记录时返回空列表且未登录被拒() {
        when(progressMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertEquals(0, service.listMyProgress(7L).size());
        BusinessException error = assertThrows(BusinessException.class, () -> service.listMyProgress(null));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
    }
}
