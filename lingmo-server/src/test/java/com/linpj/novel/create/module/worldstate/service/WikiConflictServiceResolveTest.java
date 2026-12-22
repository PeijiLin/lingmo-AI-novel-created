package com.linpj.novel.create.module.worldstate.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.kb.entity.NovelWikiConflict;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** BUG-02 回归：冲突仲裁必须校验记录存在且属于目标书，不存在时绝不假成功。 */
class WikiConflictServiceResolveTest {

    private WikiConflictServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                NovelWikiConflict.class);
    }

    @BeforeEach
    void setUp() {
        service = spy(new WikiConflictServiceImpl());
        doReturn(true).when(service).updateById(any(NovelWikiConflict.class));
    }

    private NovelWikiConflict conflict(Long id, Long bookId) {
        NovelWikiConflict c = new NovelWikiConflict();
        c.setId(id);
        c.setBookId(bookId);
        c.setStatus("PENDING_REVIEW");
        return c;
    }

    @Test
    void resolve不存在抛错() {
        doReturn(null).when(service).getById(999L);

        assertThrows(BusinessException.class, () -> service.resolve(1L, 999L, true, "x"));
        verify(service, never()).updateById(any(NovelWikiConflict.class));
    }

    @Test
    void resolve跨书抛错() {
        doReturn(conflict(7L, 2L)).when(service).getById(7L);

        assertThrows(BusinessException.class, () -> service.resolve(1L, 7L, true, "x"));
        verify(service, never()).updateById(any(NovelWikiConflict.class));
    }

    @Test
    void resolve本册正常推进() {
        doReturn(conflict(7L, 1L)).when(service).getById(7L);

        service.resolve(1L, 7L, true, "确认");

        ArgumentCaptor<NovelWikiConflict> captor = ArgumentCaptor.forClass(NovelWikiConflict.class);
        verify(service).updateById(captor.capture());
        assertEquals("RESOLVED", captor.getValue().getStatus());
    }
}
