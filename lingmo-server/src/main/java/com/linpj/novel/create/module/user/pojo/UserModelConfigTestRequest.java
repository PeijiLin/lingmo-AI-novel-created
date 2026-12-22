package com.linpj.novel.create.module.user.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 测试连接请求：可只传档位用已存配置测，也可传未保存的草稿字段先验通再存。
 * 任一字段留空时从该档位已存配置补齐，仍缺失则由服务端报参数错误。
 */
@Data
public class UserModelConfigTestRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 创作档位名（FAST/STANDARD/REFINED/PRECISE），可空 */
    private String tier;

    private String baseUrl;

    private String apiKey;

    private String model;
}
