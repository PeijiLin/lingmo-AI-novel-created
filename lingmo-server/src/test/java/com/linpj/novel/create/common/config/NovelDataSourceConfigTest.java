package com.linpj.novel.create.common.config;

import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class NovelDataSourceConfigTest {
    @Test
    void 自定义会话工厂注册章节乐观锁() throws Exception {
        var interceptor = new MyBatisPageConfig().mybatisPlusInterceptor();

        var factory = new NovelDataSourceConfig().novelSqlSessionFactory(mock(DataSource.class), interceptor);

        assertTrue(factory.getConfiguration().getInterceptors().contains(interceptor));
        assertTrue(interceptor.getInterceptors().stream().anyMatch(OptimisticLockerInnerInterceptor.class::isInstance));
    }
}
