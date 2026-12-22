package com.linpj.novel.create.module.creation.agent.context;

/**
 * 一个 prompt 段：由调用方渲染好的文本块，装配器只负责排序无关的保序拼接、计量与（启用时）裁剪。
 * text 必须自带其尾部空白（如结尾的空行），与旧字符串拼接逐字衔接。
 */
public record PromptSection(String id, ContextLayer layer, Target target, Role role, int priority, String text) {

    /** 段在裁剪中的角色：REQUIRED 永不裁；OPTIONAL 可整段丢弃；COMPRESSIBLE 可截尾保尾 */
    public enum Role { REQUIRED, OPTIONAL, COMPRESSIBLE }

    /** 段进入 system 还是 user 消息 */
    public enum Target { SYSTEM, USER }
}
