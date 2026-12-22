package com.linpj.novel.create.module.creation.pojo;

import java.util.List;

/** 一个整书任务的对话时间线 + 当前待处理卡。 */
public record BookCreationDialogueVo(List<DialogueItem> items, BookCreationAuthorRequestVo pendingRequest,
                                     BookCreationPlanProposalVo pendingProposal) {}
