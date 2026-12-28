package com.linpj.novel.create.common.config.web;

import com.linpj.novel.create.common.interceptor.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * @author HL
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /** 认证拦截器 */
    private final AuthInterceptor authInterceptor;
    /** 环境 */
    private final Environment environment;
    /** 是否文档公开Access */
    private final boolean docsPublicAccess;

    public WebMvcConfig(AuthInterceptor authInterceptor, Environment environment,
                        @Value("${novel.docs.public-access:false}") boolean docsPublicAccess) {
        this.authInterceptor = authInterceptor;
        this.environment = environment;
        this.docsPublicAccess = docsPublicAccess;
    }

    /**
     * 接口文档默认一律需要登录；仅当显式开启 novel.docs.public-access=true 且非 prod 时才免鉴权（DEF-12）。
     */
    static List<String> docExclusions(boolean prod) {
        return docExclusions(prod, false);
    }

    /** 文档Exclusions */
    static List<String> docExclusions(boolean prod, boolean publicAccess) {
        if (prod || !publicAccess) {
            return List.of();
        }
        return List.of(
                "/doc.html",
                "/webjars/**",
                "/swagger-ui.html",
                "/swagger-ui/**",
                "/swagger-resources/**",
                "/v3/api-docs/**");
    }

    private boolean isProdProfile() {
        return environment != null
                && Arrays.asList(environment.getActiveProfiles()).contains("prod");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        List<String> exclusions = new ArrayList<>(List.of(
                // 公开读接口：书目/章节/内容/榜单/阅读上报
                "/book/page",
                "/book/search",
                "/book/category/list",
                "/book/chapter/page",
                "/book/content",
                "/book/ranking",
                "/book/read/increment",
                "/book/*/comments",
                "/author/*/public",
                // 详情直读（T20 游客）：未发布守卫在 CreationBookController 内按可选登录态判断
                "/creation/bookInfo/id",
                // 认证接口
                "/user/login",
                "/user/register",
                "/user/refresh-token",
                // 找回密码申请单（T6）：匿名提交与编号查状态，防枚举设计见 PasswordResetService
                "/user/password-reset/**",
                // 运维探活：仅 health/info 免鉴权（暴露范围由 management 配置收敛，详情不下发）
                "/health",
                "/health/diagnostics", // DEF-01：实例自检探针（只读 JVM/连接池内存态指标）
                "/actuator/health",
                "/actuator/health/**",
                "/actuator/info",
                "/favicon.ico",
                "/static/**"
        ));
        exclusions.addAll(docExclusions(isProdProfile(), docsPublicAccess));
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")  // 拦截所有请求
                .excludePathPatterns(exclusions.toArray(new String[0]));
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/favicon.ico")
                .addResourceLocations("classpath:/static/favicon.ico");

        registry.addResourceHandler("/doc.html")
                .addResourceLocations("classpath:/META-INF/resources/");
        registry.addResourceHandler("/webjars/**")
                .addResourceLocations("classpath:/META-INF/resources/webjars/");
        registry.addResourceHandler("/swagger-resources/**")
                .addResourceLocations("classpath:/META-INF/resources/swagger-resources/");
        registry.addResourceHandler("/v3/api-docs/**")
                .addResourceLocations("classpath:/META-INF/resources/v3/api-docs/");

        registry.addResourceHandler("/static/**")
                .addResourceLocations("classpath:/static/");
    }
}