package com.linpj.novel.create.config;

import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** CORS 只能放行配置中列出的来源，不能反射任意 Origin。 */
class CrossOriginCorsTest {

    private CorsConfiguration mapping(String allowed) {
        CrossOrigin config = new CrossOrigin(allowed);
        CorsRegistry registry = new CorsRegistry();
        config.addCorsMappings(registry);
        Map<String, CorsConfiguration> all =
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(registry, "getCorsConfigurations");
        return all.get("/**");
    }

    @Test
    void rejectsUnknownOrigin() {
        assertThat(mapping("http://localhost:5173").checkOrigin("http://evil.example")).isNull();
    }

    @Test
    void allowsConfiguredOrigins() {
        CorsConfiguration cors = mapping("http://localhost:5173,https://app.example.com");
        assertThat(cors.checkOrigin("http://localhost:5173")).isEqualTo("http://localhost:5173");
        assertThat(cors.checkOrigin("https://app.example.com")).isEqualTo("https://app.example.com");
    }
}
