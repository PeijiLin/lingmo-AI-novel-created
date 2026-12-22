package com.linpj.novel.create.module.creation.agent.context;

/** 上下文分层：稳定内容在前、调用层在后（L0 契约 → L1 书级 → L2 章节 → L3 调用）。 */
public enum ContextLayer {
    /** L0 契约层：输出契约、安全规则、角色定义（全调用共享） */
    L0_CONTRACT,
    /** L1 书级稳定层：一本书内基本不变（世界观/设定集/人设/正典目录） */
    L1_BOOK,
    /** L2 章节层：每章变化（章卡/大纲/前情/伏笔/证据） */
    L2_CHAPTER,
    /** L3 调用层：每次变化（任务指令/草稿/问题清单/续写前缀），永远在尾部 */
    L3_CALL
}
