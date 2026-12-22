package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 整书创作开关关闭时，依赖 BookBlackboardService 的工具也必须一起缺席，
 * 否则默认配置下应用无法启动。
 */
class BlackboardToolConditionalWiringTest {

    @Configuration
    @Import({BookBlackboardService.class, BlackboardReadTool.class})
    static class WiringConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WiringConfig.class);

    @Test
    void contextStartsWithBlackboardToolAbsentWhenBookCreationDisabled() {
        runner.withPropertyValues("novel.book-creation.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(BookBlackboardService.class);
                    assertThat(context).doesNotHaveBean(BlackboardReadTool.class);
                });
    }

    @Test
    void switchAnnotationIsPresentOnDependentBean() {
        assertThat(BlackboardReadTool.class.getAnnotation(ConditionalOnProperty.class))
                .as("BlackboardReadTool 必须与 BookBlackboardService 使用同一个开关条件")
                .isNotNull();
    }
}
