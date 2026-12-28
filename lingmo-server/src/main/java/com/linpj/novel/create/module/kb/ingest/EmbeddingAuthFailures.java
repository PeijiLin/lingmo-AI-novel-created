package com.linpj.novel.create.module.kb.ingest;

import java.util.Locale;

/** Embedding 服务鉴权失败的分类与用户可见文案（不回显原始异常，避免泄露 Key 片段）。 */
public final class EmbeddingAuthFailures {

    /** CODE */
    public static final String CODE = "EMBEDDING_AUTH";
    /** MESSAGE */
    public static final String MESSAGE =
            "知识库嵌入服务鉴权失败（401），RAG 检索与回灌已暂停；正文生成不受影响，请联系管理员更新 Embedding API Key。";

    private EmbeddingAuthFailures() {
    }

    /** 异常链中任一层消息命中 401/403/未授权/无效 Key 语义即判定为鉴权失败。 */
    public static boolean isAuthFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message == null) {
                continue;
            }
            String lower = message.toLowerCase(Locale.ROOT);
            if (lower.contains("401") || lower.contains("403") || lower.contains("unauthorized")
                    || lower.contains("invalid api key") || lower.contains("incorrect api key")) {
                return true;
            }
        }
        return false;
    }
}
