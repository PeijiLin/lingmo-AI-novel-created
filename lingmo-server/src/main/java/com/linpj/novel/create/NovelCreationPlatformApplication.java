package com.linpj.novel.create;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

/**
 * @author HL
 */
@EnableAspectJAutoProxy(proxyTargetClass=true)
// 排除 PgVectorStore 自动装配：由 VectorStoreConfig 手工绑定 novelDataSource 注册自定义 pgVectorStore bean
@SpringBootApplication(exclude = { PgVectorStoreAutoConfiguration.class })
public class NovelCreationPlatformApplication {

    /** 程序入口方法 */
    public static void main(String[] args) {
        SpringApplication.run(NovelCreationPlatformApplication.class, args);
    }

}
