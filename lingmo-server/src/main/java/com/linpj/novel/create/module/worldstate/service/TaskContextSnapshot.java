package com.linpj.novel.create.module.worldstate.service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 任务级上下文快照缓存（创作链路优化 #2）：同一 PipelineRequest（一次管道执行）内，
 * 世界观 / 正典页卡 / 角色卡 / 角色关系 / 前情摘要 / 伏笔等静态上下文只装配一次，
 * 后续阶段与重写、评审、PRECISE 双稿/并行评审轮次直接复用渲染结果。
 *
 * <p>设计约束：
 * <ul>
 *   <li>生命周期跟随 PipelineRequest 实例（transient 字段，不随 Kafka / JSON 序列化）；任务结束随对象回收</li>
 *   <li>线程安全：PRECISE 并行双稿与并行 Critic 评审在弹性线程池并发读取（ConcurrentHashMap）</li>
 *   <li>值为 null 用哨兵占位（CHM 不允许 null）；loader 抛异常时不缓存（下次重试，与改造前一致）</li>
 *   <li>同一任务内 Writer 与 Critic 共享同一份正典快照 —— 两阶段看到的世界观/角色/正典绝对一致，
 *       不会因为两轮之间 Wiki 写入而出现审查基准漂移</li>
 * </ul>
 */
public final class TaskContextSnapshot {

    private static final Object NULL = new Object();

    private final ConcurrentHashMap<String, Object> values = new ConcurrentHashMap<>();

    /**
     * 按 key 取快照值：首次计算后固化，同任务内后续调用直接返回。
     *
     * @param key    层键（含出场角色/目录模式等维度，防止不同口径串用）
     * @param loader 首次加载器（返回 null 合法）
     */
    public String get(String key, Supplier<String> loader) {
        Object cached = values.get(key);
        if (cached != null) {
            return cached == NULL ? null : (String) cached;
        }
        String loaded = loader.get();
        Object value = loaded == null ? NULL : loaded;
        Object existing = values.putIfAbsent(key, value);
        if (existing != null) {
            return existing == NULL ? null : (String) existing;
        }
        return loaded;
    }

    /** 当前已缓存的层数（观测/测试用） */
    public int size() {
        return values.size();
    }
}
