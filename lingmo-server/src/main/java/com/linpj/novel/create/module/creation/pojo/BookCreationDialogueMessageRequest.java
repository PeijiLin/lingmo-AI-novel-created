package com.linpj.novel.create.module.creation.pojo;

import java.util.UUID;

/** 作者在待处理决策卡期间发送的对话消息；clientMessageId 用于幂等。 */
public record BookCreationDialogueMessageRequest(String content, UUID clientMessageId) {}
