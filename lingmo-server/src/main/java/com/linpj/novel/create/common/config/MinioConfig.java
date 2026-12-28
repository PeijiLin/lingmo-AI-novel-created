package com.linpj.novel.create.common.config;

import io.minio.MinioClient;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;


/**
 * @author HL
 */
@Configuration
@Data
@ConfigurationProperties(prefix = "minio")
public class MinioConfig {
    /** 端点 */
    private String endpoint;
    /** access键 */
    private String accessKey;
    /** 密钥键 */
    private String secretKey;

    /** Minio客户端 */
    @Bean
    public MinioClient minioClient(){
        MinioClient minioClient = MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .build();
        return minioClient;
    }
}
