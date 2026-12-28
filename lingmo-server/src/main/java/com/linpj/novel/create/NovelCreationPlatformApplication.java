package com.linpj.novel.create;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

/**
 * @author HL
 */
@EnableAspectJAutoProxy(proxyTargetClass=true)
@SpringBootApplication
public class NovelCreationPlatformApplication {

    /** 程序入口方法 */
    public static void main(String[] args) {
        SpringApplication.run(NovelCreationPlatformApplication.class, args);
    }

}
