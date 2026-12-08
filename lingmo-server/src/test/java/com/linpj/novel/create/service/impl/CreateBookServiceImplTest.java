package com.linpj.novel.create.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.pojo.dto.CreateBookAddRequest;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.vo.CreateBookVo;
import com.linpj.novel.create.producer.CreationEventProducer;
import com.linpj.novel.create.service.BookInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.dao.DuplicateKeyException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CreateBookServiceImplTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private BookInfoService bookInfoService;

    @Mock
    private CreationEventProducer creationEventProducer;

    private CreateBookServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new CreateBookServiceImpl(redisTemplate, bookInfoService, creationEventProducer));
    }

    private BookInfo book() {
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setAuthorId(8L);
        when(bookInfoService.getOne(any(LambdaQueryWrapper.class))).thenReturn(book);
        return book;
    }

    private CreateBookAddRequest request() {
        CreateBookAddRequest request = new CreateBookAddRequest();
        request.setBookId(6L);
        request.setTitle("第1章");
        request.setNumber(1);
        return request;
    }

    @Test
    void 新增章节时继承书籍作者() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));

        CreateBookVo result = service.addCreateBook(request());

        assertEquals(8L, result.getAuthorId());
        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(service).save(captor.capture());
        assertEquals(8L, captor.getValue().getAuthorId());
    }

    @Test
    void 新增时按正文重算字数() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));
        CreateBookAddRequest request = request();
        request.setWordCount(999);
        request.setContent("""
                {"type":"doc","content":[
                {"type":"paragraph","content":[{"type":"text","text":"你好 AI42"}]},
                {"type":"paragraph","content":[{"type":"text","text":"12"}]}]}
                """);

        assertEquals(4, service.addCreateBook(request).getWordCount());
    }

    @Test
    void 空文档清零而元数据更新不信任客户端字数() {
        doReturn(true).when(service).updateById(any(CreateBook.class));
        CreateBook patch = new CreateBook();
        patch.setWordCount(999);
        patch.setContent(Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph"))));
        service.updateCreateBook(patch);
        assertEquals(0, patch.getWordCount());

        patch.setContent(null);
        patch.setWordCount(999);
        service.updateCreateBook(patch);
        assertNull(patch.getWordCount());
    }

    @Test
    void 新增时同书重复章号返回业务冲突() {
        book();
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate chapter number"))
                .when(service).save(any(CreateBook.class));

        BusinessException error = assertThrows(BusinessException.class, () -> service.addCreateBook(request()));

        assertEquals(40900, error.getCode());
    }

    @Test
    void 简介映射到notes并回填VO() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));

        CreateBookAddRequest request = request();
        request.setSynopsis("  沈砚在青云山下开了一间铸钟坊。  ");
        CreateBookVo result = service.addCreateBook(request);

        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(service).save(captor.capture());
        assertEquals("沈砚在青云山下开了一间铸钟坊。", captor.getValue().getNotes());
        assertEquals("沈砚在青云山下开了一间铸钟坊。", result.getSynopsis());
        assertEquals("沈砚在青云山下开了一间铸钟坊。", result.getNotes());
    }

    @Test
    void 空简介保存为空串而非null() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));

        CreateBookAddRequest request = request();
        request.setSynopsis(null);
        service.addCreateBook(request);

        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(service).save(captor.capture());
        assertEquals("", captor.getValue().getNotes());
    }

    @Test
    void 章号缺省时取最大章号加一() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));
        CreateBook last = new CreateBook();
        last.setNumber(17);
        doReturn(last).when(service).getOne(any(LambdaQueryWrapper.class));

        CreateBookAddRequest request = request();
        request.setNumber(null);
        request.setTitle(null);
        CreateBookVo result = service.addCreateBook(request);

        assertEquals(18, result.getNumber());
        assertEquals("第18章", result.getTitle());
    }

    @Test
    void 无历史章节时章号从一开始() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));
        doReturn(null).when(service).getOne(any(LambdaQueryWrapper.class));

        CreateBookAddRequest request = request();
        request.setNumber(0);
        CreateBookVo result = service.addCreateBook(request);

        assertEquals(1, result.getNumber());
    }

    @Test
    void content为Map或List时VO输出JSON字符串且空值保持null() {
        CreateBook entity = new CreateBook();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "doc");
        doc.put("content", List.of(Map.of("type", "paragraph")));
        entity.setContent(doc);
        assertEquals("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}", service.convertToVo(entity).getContent());

        entity.setContent(List.of("甲", "乙"));
        assertEquals("[\"甲\",\"乙\"]", service.convertToVo(entity).getContent());

        entity.setContent("{\"type\":\"doc\"}");
        assertEquals("{\"type\":\"doc\"}", service.convertToVo(entity).getContent());

        entity.setContent(null);
        assertNull(service.convertToVo(entity).getContent());
    }

    @Test
    void metaOnly更新写简介但不发定稿事件() {
        doReturn(true).when(service).updateById(any(CreateBook.class));

        CreateBook patch = new CreateBook();
        patch.setId(11L);
        patch.setBookId(6L);
        patch.setTitle("雪夜");
        patch.setSynopsis("简介已更新");
        service.updateCreateBook(patch);

        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(service).updateById(captor.capture());
        assertEquals("简介已更新", captor.getValue().getNotes());
        verify(creationEventProducer, never()).sendChapterFinalized(any());
    }

    @Test
    void 带正文的更新仍然发送定稿事件() {
        doReturn(true).when(service).updateById(any(CreateBook.class));

        CreateBook patch = new CreateBook();
        patch.setId(11L);
        patch.setBookId(6L);
        patch.setContent("{\"type\":\"doc\"}");
        service.updateCreateBook(patch);

        verify(creationEventProducer).sendChapterFinalized(any());
    }

    @Test
    void 更新章节正文时剥离Tiptap文本节点里的内部标记() {
        doReturn(true).when(service).updateById(any(CreateBook.class));

        CreateBook patch = new CreateBook();
        patch.setId(11L);
        patch.setBookId(6L);
        patch.setContent(Map.of("type", "doc", "content", List.of(Map.of(
                "type", "paragraph",
                "content", List.of(Map.of("type", "text", "text", "正文<!--plot: 伏笔 -->尾"))))));

        service.updateCreateBook(patch);

        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(service).updateById(captor.capture());
        String json = com.linpj.novel.create.utils.JsonUtil.toJson(captor.getValue().getContent());
        assertEquals(false, json.contains("<!--plot"));
        assertEquals(true, json.contains("正文尾"));

        ArgumentCaptor<com.linpj.novel.create.pojo.pipeline.ChapterFinalizedMessage> event =
                ArgumentCaptor.forClass(com.linpj.novel.create.pojo.pipeline.ChapterFinalizedMessage.class);
        verify(creationEventProducer).sendChapterFinalized(event.capture());
        assertEquals(false, event.getValue().getContent().contains("<!--plot"));
    }

    @Test
    void 标题与简介长度边界() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));

        CreateBookAddRequest ok = request();
        ok.setTitle("章".repeat(50));
        ok.setSynopsis("简".repeat(200));
        assertEquals(50, service.addCreateBook(ok).getTitle().length());

        CreateBookAddRequest badTitle = request();
        badTitle.setTitle("章".repeat(51));
        assertThrows(BusinessException.class, () -> service.addCreateBook(badTitle));

        CreateBookAddRequest badSynopsis = request();
        badSynopsis.setSynopsis("简".repeat(201));
        assertThrows(BusinessException.class, () -> service.addCreateBook(badSynopsis));
    }

    @Test
    void 显式负章号被拒而非静默改号() {
        book();
        doReturn(true).when(service).save(any(CreateBook.class));

        CreateBookAddRequest negative = request();
        negative.setNumber(-5);
        assertThrows(BusinessException.class, () -> service.addCreateBook(negative));

        verify(service, never()).save(any(CreateBook.class));
    }

    @Test
    void 更新时清空标题被拒() {
        doReturn(true).when(service).updateById(any(CreateBook.class));
        CreateBook update = new CreateBook();
        update.setId(3L);
        update.setTitle("   ");

        assertThrows(BusinessException.class, () -> service.updateCreateBook(update));
        verify(service, never()).updateById(any(CreateBook.class));
    }
}
