package com.linpj.novel.create.module.user.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 用户自配大模型保存请求（按档位 upsert）。
 * apiKey 留空 = 保持已存的 Key 不变；baseUrl/model 留空同样保持已存值。
 */
@Data
public class UserModelConfigUpsertRequest implements Serializable {

    /** 序列化版本号 */
    private static final long serialVersionUID = 1L;

    /** 接口地址（OpenAI 兼容，不带末尾 /v1 亦可，服务端原样使用） */
    private String baseUrl;

    /** API Key 明文（仅传输与加密落库，永不回显）；留空表示不变 */
    private String apiKey;

    /** 模型名（如 deepseek-v3.2） */
    private String model;

    /** 是否启用该档位配置；null = 保持现状（新建默认启用） */
    private Boolean enabled;
}
