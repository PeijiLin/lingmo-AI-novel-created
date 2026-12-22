package com.linpj.novel.create.module.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 用户自配大模型（按创作档位一行）：apiKey 只存密文与掩码，永不存明文。
 *
 * @TableName user_model_config
 */
@TableName(value = "user_model_config")
@Data
public class UserModelConfig implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 创作档位：CreationMode 名称（FAST/STANDARD/REFINED/PRECISE） */
    private String tier;

    /** OpenAI 兼容接口地址（不带末尾斜杠，如 https://api.deepseek.com/v1） */
    private String baseUrl;

    /** AES-256-GCM 密文（Base64，含随机 nonce 前缀） */
    private String apiKeyEncrypted;

    /** 仅尾号的展示掩码（如 ••••1234），不含可还原信息 */
    private String apiKeyMasked;

    private String model;

    private Boolean enabled;

    /** 每次保存自增：异步任务快照与模型缓存以此为版本键 */
    private Integer version;

    private Date createdAt;

    private Date updatedAt;
}
