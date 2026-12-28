package com.linpj.novel.create.module.creation.pipeline.model;

import java.io.Serial;
import java.io.Serializable;

/**
 * 一次运行使用的模型引用（显式传递，不经线程上下文）：
 * configId 标识用户在某档位配置的模型行，configVersion 记录提交时版本（可观测用）。
 * 运行期语义见 UserModelResolver：以当前配置行为准（改配置对尚未首次解析的调用生效），
 * 配置删除/禁用后立即回落平台模型；configId 为 null 表示平台默认模型
 * （未配置该档位的用户与全部存量路径），该决定经异步消息以显式标记定版传递。
 * 绝不携带 API Key 明文，可安全经 Kafka 消息与任务行传递。
 */
public record ModelRef(Long userId, CreationMode mode, Long configId, Integer configVersion,
                       String modelName) implements Serializable {

    /** 序列化版本号 */
    @Serial
    private static final long serialVersionUID = 1L;

    /** platform */
    public static ModelRef platform(Long userId, CreationMode mode) {
        return new ModelRef(userId, mode == null ? CreationMode.FAST : mode, null, null, null);
    }

    public boolean isPlatform() {
        return configId == null;
    }

    /** 派生同用户另一档位的引用（整书重点章提档按章卡档位取配置时用）。 */
    public ModelRef withMode(CreationMode newMode) {
        return new ModelRef(userId, newMode, configId, configVersion, modelName);
    }
}
