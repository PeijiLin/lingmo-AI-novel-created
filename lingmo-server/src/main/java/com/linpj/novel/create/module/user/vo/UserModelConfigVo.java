package com.linpj.novel.create.module.user.vo;

import com.linpj.novel.create.module.user.entity.UserModelConfig;
import lombok.Data;

import java.io.Serializable;

/**
 * 用户自配大模型展示对象：只含掩码后的 Key 信息，绝无密文与明文。
 */
@Data
public class UserModelConfigVo implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 创作档位名 */
    private String tier;

    /** 是否已配置（未配置时前端应展示“平台默认”） */
    private boolean configured;

    private String baseUrl;

    /** 掩码后的 Key（如 ••••9f3a），仅展示 */
    private String apiKeyMasked;

    private String model;

    private boolean enabled;

    private Integer version;

    public static UserModelConfigVo unconfigured(String tier) {
        var vo = new UserModelConfigVo();
        vo.setTier(tier);
        vo.setConfigured(false);
        vo.setEnabled(false);
        return vo;
    }

    public static UserModelConfigVo from(UserModelConfig row) {
        var vo = new UserModelConfigVo();
        vo.setTier(row.getTier());
        vo.setConfigured(true);
        vo.setBaseUrl(row.getBaseUrl());
        vo.setApiKeyMasked(row.getApiKeyMasked());
        vo.setModel(row.getModel());
        vo.setEnabled(Boolean.TRUE.equals(row.getEnabled()));
        vo.setVersion(row.getVersion());
        return vo;
    }
}
