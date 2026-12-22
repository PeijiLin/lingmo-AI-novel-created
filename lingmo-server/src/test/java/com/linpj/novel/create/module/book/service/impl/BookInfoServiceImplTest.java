package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.module.book.dto.BookCreateRequest;
import com.linpj.novel.create.module.book.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.module.book.dto.BookPageRequest;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.book.entity.BookCategory;
import com.linpj.novel.create.module.book.entity.BookContent;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.CreateBook;
import com.linpj.novel.create.module.book.vo.BookInfoListVo;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookCategoryService;
import com.linpj.novel.create.module.book.service.BookContentService;
import com.linpj.novel.create.common.utils.FileUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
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

    @BeforeAll
    static void initEntityMetadata() {
        // 分类清空走 LambdaUpdateWrapper，单测需注册 BookInfo 列缓存（同书架移除回归写法）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                BookInfo.class);
    }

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

    @Test
    @SuppressWarnings("unchecked")
    void pageSizeNonPositiveIsRejected() {
        BookPageRequest zero = new BookPageRequest();
        zero.setPageNum(1);
        zero.setPageSize(0);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.pageBookList(zero));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());

        BookPageRequest negative = new BookPageRequest();
        negative.setPageNum(1);
        negative.setPageSize(-5);
        assertThrows(BusinessException.class, () -> service.pageBookList(negative));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageNumBelowOneClampedToFirstPage() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        BookPageRequest req = new BookPageRequest();
        req.setPageNum(0);
        req.setPageSize(10);

        assertEquals(1, service.pageBookList(req).getCurrent());
    }

    @Test
    @SuppressWarnings("unchecked")
    void repeatedReadingCountWithinWindowCountedOnce() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(any(), any(), org.mockito.ArgumentMatchers.<Duration>any()))
                .thenReturn(true, false);
        doReturn(true).when(service).update(org.mockito.ArgumentMatchers.<Wrapper<BookInfo>>any());

        service.incrementReadingCount(11L);
        service.incrementReadingCount(11L);

        // 原子自增：只走一条带 visit_count 自增的 update，不再读改写整行
        verify(service, org.mockito.Mockito.times(1)).update(org.mockito.ArgumentMatchers.<Wrapper<BookInfo>>any());
        verify(service, never()).updateById(any(BookInfo.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anonymousReadingCountDedupedByIp() {
        UserStatusContext.clear(); // 防其他用例残留登录态污染匿名分支
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(any(), any(), org.mockito.ArgumentMatchers.<Duration>any()))
                .thenReturn(true, false);
        doReturn(true).when(service).update(org.mockito.ArgumentMatchers.<Wrapper<BookInfo>>any());

        service.incrementReadingCount(11L, null, "1.2.3.4");
        service.incrementReadingCount(11L, null, "1.2.3.4");

        verify(service, org.mockito.Mockito.times(1)).update(org.mockito.ArgumentMatchers.<Wrapper<BookInfo>>any());
        verify(values, org.mockito.Mockito.atLeastOnce())
                .setIfAbsent(eq("read:count:anon:1.2.3.4:11"), eq("1"), org.mockito.ArgumentMatchers.<Duration>any());
    }

    /* ---------------- T9 排行分榜（日统计） ---------------- */

    @Test
    @SuppressWarnings("unchecked")
    void 阅读计数同步写入当日统计行() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(any(), any(), org.mockito.ArgumentMatchers.<Duration>any())).thenReturn(true);
        doReturn(true).when(service).update(org.mockito.ArgumentMatchers.<Wrapper<BookInfo>>any());

        com.linpj.novel.create.module.book.mapper.BookVisitDailyMapper dailyMapper =
                org.mockito.Mockito.mock(com.linpj.novel.create.module.book.mapper.BookVisitDailyMapper.class);
        when(dailyMapper.upsertDaily(any(), any())).thenReturn(1);
        ReflectionTestUtils.setField(service, "bookVisitDailyMapper", dailyMapper);

        service.incrementReadingCount(11L);

        // 终审 Important-2：当日统计走原子 ON CONFLICT upsert（不再先查后写）
        verify(dailyMapper).upsertDaily(11L, java.time.LocalDate.now());
    }

    @Test
    void 总榜排除零阅读书籍() {
        doReturn(java.util.List.of()).when(service).list(any(Wrapper.class));

        service.queryRanking(20);

        ArgumentCaptor<Wrapper<BookInfo>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).list(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("visit_count"), sql);
        org.junit.jupiter.api.Assertions.assertTrue(
                ((LambdaQueryWrapper<?>) captor.getValue()).getParamNameValuePairs().values().stream()
                        .anyMatch(v -> "0".equals(String.valueOf(v))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void 周榜按窗口阅读量排序并回填periodVisits() {
        com.linpj.novel.create.module.book.mapper.BookVisitDailyMapper dailyMapper =
                org.mockito.Mockito.mock(com.linpj.novel.create.module.book.mapper.BookVisitDailyMapper.class);
        ReflectionTestUtils.setField(service, "bookVisitDailyMapper", dailyMapper);
        com.linpj.novel.create.module.book.entity.BookVisitDaily agg7 = new com.linpj.novel.create.module.book.entity.BookVisitDaily();
        agg7.setBookId(7L);
        agg7.setVisitCount(9);
        com.linpj.novel.create.module.book.entity.BookVisitDaily agg6 = new com.linpj.novel.create.module.book.entity.BookVisitDaily();
        agg6.setBookId(6L);
        agg6.setVisitCount(5);
        when(dailyMapper.selectList(any())).thenReturn(java.util.List.of(agg7, agg6));

        BookInfo book6 = new BookInfo();
        book6.setId(6L);
        book6.setBookName("雾港来信");
        book6.setIsDeleted(0);
        book6.setIsTest(0);
        BookInfo book7 = new BookInfo();
        book7.setId(7L);
        book7.setBookName("雾中灯塔");
        book7.setIsDeleted(0);
        book7.setIsTest(0);
        doReturn(java.util.List.of(book6, book7)).when(service).listByIds(any(java.util.Collection.class));

        var result = service.queryRanking(20, "WEEK", null);

        assertEquals(2, result.size());
        assertEquals("雾中灯塔", result.get(0).getBookName());
        assertEquals(9L, result.get(0).getPeriodVisits());
        assertEquals(5L, result.get(1).getPeriodVisits());
    }

    @Test
    void 非法榜单周期参数拒绝而非静默归一() {
        // DEF-16：period 非法值应抛 40000，不再静默回退总榜
        var ex = assertThrows(com.linpj.novel.create.common.exception.BusinessException.class,
                () -> service.queryRanking(20, "DAY' OR 1=1--", null));
        assertEquals(com.linpj.novel.create.common.exception.ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }

    /* ---------------- B2 完结标记 ---------------- */

    private BookInfoUpdateRequest updateRequest(Integer bookStatus) {
        BookInfoUpdateRequest request = new BookInfoUpdateRequest();
        request.setBookId(6L);
        request.setBookName("雾港夜行");
        request.setBookStatus(bookStatus);
        return request;
    }

    private void stubBookForUpdate() {
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setBookName("雾港夜行");
        book.setBookStatus(0);
        doReturn(book).when(service).getById(6L);
        doReturn(true).when(service).updateById(any(BookInfo.class));
    }

    @Test
    void 标记完结时patch写入bookStatus为1() {
        stubBookForUpdate();

        service.updateBookInfo(updateRequest(1));

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(1, captor.getValue().getBookStatus());
    }

    @Test
    void 恢复连载时patch写入bookStatus为0() {
        stubBookForUpdate();

        service.updateBookInfo(updateRequest(0));

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(0, captor.getValue().getBookStatus());
    }

    @Test
    void bookStatus非法取值被拒且不落库() {
        stubBookForUpdate();

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateBookInfo(updateRequest(2)));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(service, never()).updateById(any(BookInfo.class));
    }

    @Test
    void bookStatus为空表示不变更不写入该列() {
        stubBookForUpdate();

        service.updateBookInfo(updateRequest(null));

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(null, captor.getValue().getBookStatus());
    }

    /* ---------------- B3 分类贯通 ---------------- */

    private BookCategoryService categoryService() {
        BookCategoryService categories = org.mockito.Mockito.mock(BookCategoryService.class);
        ReflectionTestUtils.setField(service, "bookCategoryService", categories);
        return categories;
    }

    private void stubAuthorForCreate() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(7L);
        author.setPenName("执墨君");
        when(authorInfoService.getById(5L)).thenReturn(author);
        doReturn(true).when(service).save(any(BookInfo.class));
    }

    @Test
    void 建书带分类时落categoryId与分类名且方向以分类为准() {
        stubAuthorForCreate();
        BookCategory category = new BookCategory();
        category.setId(21L);
        category.setName("悬疑");
        category.setWorkDirection("男频");
        when(categoryService().getById(21L)).thenReturn(category);

        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("雾港夜行");
        request.setAuthorId(5L);
        request.setWorkDirection("女频");
        request.setCategoryId(21L);

        BookInfoListVo result = service.createBook(request);

        assertEquals(21L, result.getCategoryId());
        assertEquals("悬疑", result.getCategoryName());
        assertEquals("男频", result.getWorkDirection());
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).save(captor.capture());
        assertEquals(21L, captor.getValue().getCategoryId());
        assertEquals("悬疑", captor.getValue().getCategoryName());
    }

    @Test
    void 建书分类不存在被拒且不落库() {
        stubAuthorForCreate();
        when(categoryService().getById(99L)).thenReturn(null);

        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("雾港夜行");
        request.setAuthorId(5L);
        request.setCategoryId(99L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.createBook(request));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(service, never()).save(any(BookInfo.class));
    }

    @Test
    void 建书负分类ID被拒() {
        stubAuthorForCreate();
        categoryService();

        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("雾港夜行");
        request.setAuthorId(5L);
        request.setCategoryId(-1L);

        assertThrows(BusinessException.class, () -> service.createBook(request));
        verify(service, never()).save(any(BookInfo.class));
    }

    @Test
    void 编辑改分类时patch写入新分类且方向以分类为准() {
        stubBookForUpdate();
        BookCategory category = new BookCategory();
        category.setId(22L);
        category.setName("古代言情");
        category.setWorkDirection("女频");
        when(categoryService().getById(22L)).thenReturn(category);

        BookInfoUpdateRequest request = updateRequest(null);
        request.setCategoryId(22L);
        service.updateBookInfo(request);

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(22L, captor.getValue().getCategoryId());
        assertEquals("古代言情", captor.getValue().getCategoryName());
        assertEquals("女频", captor.getValue().getWorkDirection());
    }

    @Test
    void 编辑清空分类categoryId为0时走wrapper置空两列() {
        stubBookForUpdate();
        categoryService();
        doReturn(true).when(service).update(any(Wrapper.class));

        BookInfoUpdateRequest request = updateRequest(null);
        request.setCategoryId(0L);
        service.updateBookInfo(request);

        ArgumentCaptor<Wrapper<BookInfo>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).update(captor.capture());
        org.junit.jupiter.api.Assertions.assertTrue(
                ((com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BookInfo>) captor.getValue())
                        .getSqlSet().contains("category_id"),
                ((com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BookInfo>) captor.getValue()).getSqlSet());
    }

    @Test
    void 编辑分类不存在被拒且不落库() {
        stubBookForUpdate();
        when(categoryService().getById(99L)).thenReturn(null);

        BookInfoUpdateRequest request = updateRequest(null);
        request.setCategoryId(99L);

        assertThrows(BusinessException.class, () -> service.updateBookInfo(request));
        verify(service, never()).updateById(any(BookInfo.class));
    }

    @Test
    void 编辑不带分类时不触达分类服务也不清空() {
        stubBookForUpdate();
        BookCategoryService categories = categoryService();

        service.updateBookInfo(updateRequest(null));

        verify(categories, never()).getById(any());
        verify(service, never()).update(any(Wrapper.class));
    }

    /* ---------------- B4 全书导出 ---------------- */

    private BookInfo exportBookFixture() {
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setBookName("雾港夜行");
        book.setAuthorName("执墨君");
        book.setBookDesc("旧邮差的最后一封信");
        doReturn(book).when(service).getById(6L);
        return book;
    }

    private static String exportText(BookInfoServiceImplTest self, String format, String source) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        self.service.exportBook(6L, format, source, out);
        return out.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void 导出发布版按章号拼接书头与章节正文() {
        exportBookFixture();
        com.linpj.novel.create.module.book.entity.BookChapter ch1 = new com.linpj.novel.create.module.book.entity.BookChapter();
        ch1.setId(101L);
        ch1.setChapterNum(2);
        ch1.setChapterName("雾起");
        com.linpj.novel.create.module.book.entity.BookChapter ch2 = new com.linpj.novel.create.module.book.entity.BookChapter();
        ch2.setId(102L);
        ch2.setChapterNum(1);
        ch2.setChapterName("夜行");
        doReturn(java.util.List.of(ch1, ch2)).when(bookChapterService).list(any(LambdaQueryWrapper.class));
        BookContent c1 = new BookContent();
        c1.setChapterId(101L);
        c1.setContent("第二章正文");
        BookContent c2 = new BookContent();
        c2.setChapterId(102L);
        c2.setContent("第一章正文");
        doReturn(java.util.List.of(c1, c2)).when(bookContentService).list(any(LambdaQueryWrapper.class));

        String text = exportText(this, "txt", "published");

        org.junit.jupiter.api.Assertions.assertTrue(text.contains("《雾港夜行》"), text);
        org.junit.jupiter.api.Assertions.assertTrue(text.contains("执墨君"), text);
        org.junit.jupiter.api.Assertions.assertTrue(text.indexOf("第一章正文") < text.indexOf("第二章正文"),
                "必须按章号升序拼接（服务端列表序不保证）：\n" + text);
        org.junit.jupiter.api.Assertions.assertTrue(text.indexOf("夜行") < text.indexOf("雾起"), text);
    }

    @Test
    void 导出草稿版Markdown未发布章节带草稿标记() {
        exportBookFixture();
        com.linpj.novel.create.module.book.mapper.CreateBookMapper drafts =
                org.mockito.Mockito.mock(com.linpj.novel.create.module.book.mapper.CreateBookMapper.class);
        ReflectionTestUtils.setField(service, "createBookMapper", drafts);
        CreateBook d1 = new CreateBook();
        d1.setId(201L);
        d1.setNumber(1);
        d1.setTitle("初稿章");
        d1.setContent("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"草稿正文\"}]}]}");
        CreateBook d2 = new CreateBook();
        d2.setId(202L);
        d2.setNumber(2);
        d2.setTitle("已发章");
        d2.setContent("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"发布正文\"}]}]}");
        d2.setPublishedTime(new java.util.Date());
        when(drafts.selectList(any())).thenReturn(java.util.List.of(d1, d2));

        String text = exportText(this, "md", "draft");

        org.junit.jupiter.api.Assertions.assertTrue(text.contains("# 《雾港夜行》"), text);
        org.junit.jupiter.api.Assertions.assertTrue(text.contains("初稿章（草稿）"), text);
        org.junit.jupiter.api.Assertions.assertTrue(text.contains("已发章\n") || text.contains("已发章\r"), text);
        org.junit.jupiter.api.Assertions.assertTrue(text.contains("草稿正文") && text.contains("发布正文"), text);
    }

    @Test
    void 导出非法格式与非法来源被拒() {
        exportBookFixture();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        assertThrows(BusinessException.class, () -> service.exportBook(6L, "pdf", "published", out));
        assertThrows(BusinessException.class, () -> service.exportBook(6L, "txt", "everything", out));
    }

    @Test
    void 导出作品不存在被拒() {
        doReturn(null).when(service).getById(6L);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.exportBook(6L, "txt", "published", out));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
    }

    /* ---------------- B5 标签 ---------------- */

    @Test
    void 建书带标签时trim后以JSON落库并回读() {
        stubAuthorForCreate();
        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("雾港夜行");
        request.setAuthorId(5L);
        request.setTags(java.util.List.of(" 悬疑 ", "都市", "悬疑"));

        BookInfoListVo result = service.createBook(request);

        assertEquals(java.util.List.of("悬疑", "都市"), result.getTags());
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).save(captor.capture());
        org.junit.jupiter.api.Assertions.assertTrue(captor.getValue().getTags().contains("悬疑"));
    }

    @Test
    void 建书标签超限被拒() {
        stubAuthorForCreate();
        BookCreateRequest tooMany = new BookCreateRequest();
        tooMany.setBookName("雾港夜行");
        tooMany.setAuthorId(5L);
        tooMany.setTags(java.util.List.of("一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一"));
        assertThrows(BusinessException.class, () -> service.createBook(tooMany));

        BookCreateRequest tooLong = new BookCreateRequest();
        tooLong.setBookName("雾港夜行");
        tooLong.setAuthorId(5L);
        tooLong.setTags(java.util.List.of("标".repeat(21)));
        assertThrows(BusinessException.class, () -> service.createBook(tooLong));
        verify(service, never()).save(any(BookInfo.class));
    }

    @Test
    void 建书简介与方向超限被拒() {
        stubAuthorForCreate();
        BookCreateRequest tooLongDesc = new BookCreateRequest();
        tooLongDesc.setBookName("雾港夜行");
        tooLongDesc.setAuthorId(5L);
        tooLongDesc.setBookDesc("介".repeat(5001));
        BusinessException descError = assertThrows(BusinessException.class, () -> service.createBook(tooLongDesc));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), descError.getCode());

        BookCreateRequest tooLongDir = new BookCreateRequest();
        tooLongDir.setBookName("雾港夜行");
        tooLongDir.setAuthorId(5L);
        tooLongDir.setWorkDirection("方向".repeat(11)); // 22 字 > 上限 20
        assertThrows(BusinessException.class, () -> service.createBook(tooLongDir));
        verify(service, never()).save(any(BookInfo.class));
    }

    @Test
    void 编辑标签设置与清空() {
        stubBookForUpdate();
        BookInfoUpdateRequest set = updateRequest(null);
        set.setTags(java.util.List.of("仙侠", " 热血 "));
        service.updateBookInfo(set);
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        org.junit.jupiter.api.Assertions.assertTrue(captor.getValue().getTags().contains("仙侠"));

        stubBookForUpdate();
        BookInfoUpdateRequest clear = updateRequest(null);
        clear.setTags(java.util.List.of());
        service.updateBookInfo(clear);
        ArgumentCaptor<BookInfo> captor2 = ArgumentCaptor.forClass(BookInfo.class);
        verify(service, org.mockito.Mockito.times(2)).updateById(captor2.capture());
        assertEquals("[]", captor2.getAllValues().get(1).getTags());
    }

    @Test
    void 编辑标签为null表示不变更() {
        stubBookForUpdate();
        service.updateBookInfo(updateRequest(null));

        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals(null, captor.getValue().getTags());
    }

    @Test
    void 发现页按标签筛选时通配符被转义() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        BookPageRequest req = new BookPageRequest();
        ReflectionTestUtils.setField(req, "tag", "悬%疑_");
        req.setPageNum(1);
        req.setPageSize(10);
        service.pageBookList(req);

        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("tags"), sql);
        boolean escaped = captor.getValue().getParamNameValuePairs().values().stream()
                .anyMatch(v -> v != null && String.valueOf(v).contains("\\%") && String.valueOf(v).contains("\\_"));
        org.junit.jupiter.api.Assertions.assertTrue(escaped, captor.getValue().getParamNameValuePairs().toString());
    }

    /* ---------------- C1 书目搜索 ---------------- */

    @Test
    void 搜索按书名或作者模糊匹配且通配符被转义() {
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        service.searchBooks("雾%_\\港", 1, 10);

        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("book_name"), sql);
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("author_name"), sql);
        boolean escaped = captor.getValue().getParamNameValuePairs().values().stream()
                .anyMatch(v -> v != null && String.valueOf(v).contains("\\%"));
        org.junit.jupiter.api.Assertions.assertTrue(escaped, captor.getValue().getParamNameValuePairs().toString());
    }

    @Test
    void 搜索空关键词返回空页不查库() {
        Page<BookInfoListVo> result = service.searchBooks("  ", 1, 10);

        assertEquals(0, result.getTotal());
        org.junit.jupiter.api.Assertions.assertTrue(result.getRecords().isEmpty());
        verify(service, never()).page(any(Page.class), any(LambdaQueryWrapper.class));
    }

    /* ---------------- T5 测试书展示治理（is_test） ---------------- */

    @Test
    void 发现分页查询排除测试书() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        BookPageRequest req = new BookPageRequest();
        req.setPageNum(1);
        req.setPageSize(10);
        service.pageBookList(req);

        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("is_test"), sql);
    }

    @Test
    void 搜索查询排除测试书() {
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        service.searchBooks("雾港", 1, 10);

        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("is_test"), sql);
    }

    @Test
    void 排行查询排除测试书() {
        doReturn(java.util.List.of()).when(service).list(any(Wrapper.class));

        service.queryRanking(20);

        ArgumentCaptor<Wrapper<BookInfo>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).list(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("is_test"), sql);
    }

    /* ---------------- T8 发现分页排序 ---------------- */

    private String capturePageSql(BookPageRequest req) {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));
        req.setPageNum(1);
        req.setPageSize(10);
        service.pageBookList(req);
        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        return captor.getValue().getSqlSegment();
    }

    @Test
    void 发现分页最热排序按阅读量且包含已完结书() {
        BookPageRequest req = new BookPageRequest();
        req.setSortMode("HOTTEST");
        String sql = capturePageSql(req);
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("visit_count"), sql);
        org.junit.jupiter.api.Assertions.assertFalse(sql.contains("book_status"), sql);
    }

    @Test
    void 发现分页字数排序按总字数() {
        BookPageRequest req = new BookPageRequest();
        req.setSortMode("WORD_COUNT");
        String sql = capturePageSql(req);
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("word_count"), sql);
    }

    @Test
    void 发现分页非法排序值回退最新排序() {
        BookPageRequest req = new BookPageRequest();
        req.setSortMode("DROP TABLE");
        String sql = capturePageSql(req);
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("create_time"), sql);
        org.junit.jupiter.api.Assertions.assertFalse(sql.contains("visit_count"), sql);
    }

    @Test
    void 搜索按字数排序() {
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        service.searchBooks("雾港", 1, 10, "WORD_COUNT");

        ArgumentCaptor<LambdaQueryWrapper<BookInfo>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).page(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(sql.contains("word_count"), sql);
    }

    /* ---------------- C3 作者公开主页 ---------------- */

    @Test
    void 作者公开资料只包含已有可读章节的作品() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setPenName("执墨君");
        author.setWorkDirection("男频");
        when(authorInfoService.getById(5L)).thenReturn(author);
        BookInfo published = new BookInfo();
        published.setId(6L);
        published.setAuthorId(5L);
        published.setBookName("雾港夜行");
        BookInfo draftOnly = new BookInfo();
        draftOnly.setId(7L);
        draftOnly.setAuthorId(5L);
        draftOnly.setBookName("未发布草稿书");
        doReturn(java.util.List.of(published, draftOnly)).when(service).list(any(LambdaQueryWrapper.class));
        com.linpj.novel.create.module.book.entity.BookChapter chapter = new com.linpj.novel.create.module.book.entity.BookChapter();
        chapter.setId(1L);
        when(bookChapterService.listReadable(6L)).thenReturn(java.util.List.of(chapter));
        when(bookChapterService.listReadable(7L)).thenReturn(java.util.List.of());

        com.linpj.novel.create.module.user.vo.AuthorPublicVo vo = service.getAuthorPublicProfile(5L);

        assertEquals("执墨君", vo.getPenName());
        assertEquals("男频", vo.getWorkDirection());
        assertEquals(1, vo.getBooks().size());
        assertEquals(6L, vo.getBooks().get(0).getId());
    }

    @Test
    void 作者不存在时公开资料返回404() {
        when(authorInfoService.getById(5L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class, () -> service.getAuthorPublicProfile(5L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
    }

    /* ---------------- B1 封面上传 ---------------- */

    @Mock
    private FileUtil fileUtil;

    private void installFileUtil() {
        ReflectionTestUtils.setField(service, "fileUtil", fileUtil);
    }

    private BookInfo bookWithCover(String picUrl) {
        BookInfo book = new BookInfo();
        book.setId(6L);
        book.setPicUrl(picUrl);
        doReturn(book).when(service).getById(6L);
        return book;
    }

    private static MultipartFile image(String filename, String contentType, int size) {
        return new MockMultipartFile("file", filename, contentType, new byte[size]);
    }

    /** DEF-09：真实可解码图片字节（ImageIO 生成），供“合法上传”路径用 */
    private static byte[] realImageBytes(String format) {
        try {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, format, out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 上传封面回写picUrl并清理旧对象() {
        installFileUtil();
        bookWithCover("http://minio/bucket/old.png");
        when(fileUtil.upload(any(byte[].class), anyString(), anyString()))
                .thenReturn("http://minio/bucket/new.png");
        doReturn(true).when(service).updateById(any(BookInfo.class));

        String result = service.uploadBookCover(6L,
                new MockMultipartFile("file", "cover.png", "image/png", realImageBytes("png")));

        assertEquals("http://minio/bucket/new.png", result);
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals("http://minio/bucket/new.png", captor.getValue().getPicUrl());
        verify(fileUtil).deleteByUrl("http://minio/bucket/old.png");
    }

    @Test
    void 无旧封面时不尝试删除对象() {
        installFileUtil();
        bookWithCover(null);
        when(fileUtil.upload(any(byte[].class), anyString(), anyString()))
                .thenReturn("http://minio/bucket/new.jpg");
        doReturn(true).when(service).updateById(any(BookInfo.class));

        service.uploadBookCover(6L,
                new MockMultipartFile("file", "cover.jpg", "image/jpeg", realImageBytes("jpg")));

        verify(fileUtil, never()).deleteByUrl(any());
    }

    @Test
    void 超过2MB或空文件被拒且不上传() {
        installFileUtil();
        bookWithCover(null);

        BusinessException big = assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("big.png", "image/png", 2 * 1024 * 1024 + 1)));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), big.getCode());
        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("empty.png", "image/png", 0)));
        assertThrows(BusinessException.class, () -> service.uploadBookCover(6L, null));
        verify(fileUtil, never()).upload(any(MultipartFile.class));
        verify(fileUtil, never()).upload(any(byte[].class), anyString(), anyString());
        verify(service, never()).updateById(any(BookInfo.class));
    }

    @Test
    void 非白名单格式或类型被拒() {
        installFileUtil();
        bookWithCover(null);

        // gif 不在 jpg/png/webp 白名单内；扩展名与声明类型都须过白名单
        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("anim.gif", "image/gif", 100)));
        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("fake.png", "text/plain", 100)));
        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("noext", "image/png", 100)));
        // DEF-09：纯文本改名为 png 同样被拒（魔数/解码校验）
        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("text.png", "image/png", 100)));
        verify(fileUtil, never()).upload(any(MultipartFile.class));
        verify(fileUtil, never()).upload(any(byte[].class), anyString(), anyString());
    }

    @Test
    void 作品不存在被拒() {
        installFileUtil();
        doReturn(null).when(service).getById(6L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L, image("cover.png", "image/png", 100)));

        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
        verify(fileUtil, never()).upload(any(MultipartFile.class));
        verify(fileUtil, never()).upload(any(byte[].class), anyString(), anyString());
    }

    @Test
    void 落库失败时清理刚上传的新对象且不删除旧封面() {
        installFileUtil();
        bookWithCover("http://minio/bucket/old.png");
        when(fileUtil.upload(any(byte[].class), anyString(), anyString()))
                .thenReturn("http://minio/bucket/new.png");
        doReturn(false).when(service).updateById(any(BookInfo.class));

        assertThrows(BusinessException.class,
                () -> service.uploadBookCover(6L,
                        new MockMultipartFile("file", "cover.png", "image/png", realImageBytes("png"))));

        verify(fileUtil).deleteByUrl("http://minio/bucket/new.png");
        verify(fileUtil, never()).deleteByUrl("http://minio/bucket/old.png");
    }
}
