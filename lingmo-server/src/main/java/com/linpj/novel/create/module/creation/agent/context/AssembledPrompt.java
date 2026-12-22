package com.linpj.novel.create.module.creation.agent.context;

/** 装配结果：system/user 双消息文本 + 本次调用的审计清单。 */
public record AssembledPrompt(String system, String user, PromptManifest manifest) {
}
