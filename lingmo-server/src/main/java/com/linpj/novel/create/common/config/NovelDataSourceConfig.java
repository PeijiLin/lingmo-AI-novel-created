package com.linpj.novel.create.common.config;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;

/** 小说数据来源配置类 */
@Configuration
@MapperScan(basePackages = {
        "com.linpj.novel.create.module.user.mapper",
        "com.linpj.novel.create.module.book.mapper",
        "com.linpj.novel.create.module.creation.mapper",
        "com.linpj.novel.create.module.kb.mapper",
        "com.linpj.novel.create.module.worldstate.mapper"
}, sqlSessionTemplateRef = "novelSqlSessionTemplate")
public class NovelDataSourceConfig {

    /** 小说数据来源 */
    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.novel-system")
    public DataSource novelDataSource() {
        return DataSourceBuilder.create().build();
    }

    /** 小说SQL会话工厂 */
    @Bean
    @Primary
    public SqlSessionFactory novelSqlSessionFactory(@Qualifier("novelDataSource") DataSource dataSource,
                                                    MybatisPlusInterceptor interceptor) throws Exception {
        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(dataSource);
        bean.setPlugins(interceptor);
        // 可选：设置 MyBatis-Plus 全局配置
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        bean.setConfiguration(configuration);
        // 与 application.yml 的 id-type: auto 对齐：自定义 SqlSessionFactory 不会自动读 yml 全局配置，
        // 否则未显式声明 @TableId(type=AUTO) 的实体走雪花 ID，前端 JS 会丢精度（>2^53）。
        GlobalConfig globalConfig = new GlobalConfig();
        globalConfig.setDbConfig(new GlobalConfig.DbConfig().setIdType(IdType.AUTO));
        bean.setGlobalConfig(globalConfig);
        try {
            bean.setMapperLocations(new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/mapper/**/*.xml"));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load MyBatis mapper XMLs", e);
        }
        return bean.getObject();
    }

    /** 小说SQL会话模板 */
    @Bean
    @Primary
    public SqlSessionTemplate novelSqlSessionTemplate(@Qualifier("novelSqlSessionFactory") SqlSessionFactory sqlSessionFactory) {
        return new SqlSessionTemplate(sqlSessionFactory);
    }
}
