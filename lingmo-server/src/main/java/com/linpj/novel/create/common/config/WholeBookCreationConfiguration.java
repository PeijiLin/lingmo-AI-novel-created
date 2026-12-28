package com.linpj.novel.create.common.config;

import com.linpj.novel.create.common.constant.CreationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Whole书籍创建配置类 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class WholeBookCreationConfiguration {
    /** whole书籍创建主题 */
    @Bean
    public NewTopic wholeBookCreationTopic() {
        return new NewTopic(CreationTopics.BOOK_CREATION, 10, (short) 1);
    }
}
