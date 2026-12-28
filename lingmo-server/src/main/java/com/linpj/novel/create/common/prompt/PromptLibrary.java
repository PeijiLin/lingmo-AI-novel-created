package com.linpj.novel.create.common.prompt;

import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 提示词库（B5）：静态提示词外置于 classpath:prompts/*.yaml，全仓唯一读取入口。
 *
 * <p>约束（有意设计，勿改）：
 * <ul>
 *   <li><b>只放静态文本</b>：动态数据（标题/设定/材料/检索片段）一律由代码拼接；
 *       不引入模板引擎——提示词内含 JSON 示例与 {} 字符，转义风险高；</li>
 *   <li><b>加载即冻结</b>：类加载时一次性读取为不可变 Map，运行期不可变、无热重载
 *       ——kill-resume 重放确定性与 ModelCallRecorder 回放确定性依赖文本不变；</li>
 *   <li><b>fail-fast</b>：缺文件/缺 version/缺 key 立即抛错（首次类加载即暴露，不静默降级）；</li>
 *   <li><b>版本</b>：各 yaml 头部 version 字段为后续录制行 promptVersion 预留。</li>
 * </ul>
 *
 * <p>文本以 UTF-8 读取；YAML 块标量 {@code |} 与 Java 文本块同为「内容 + 单个尾随换行」，
 * 搬迁时保持逐字节一致。
 *
 * @author HL
 */
public final class PromptLibrary {

    /** FILES */
    private static final String[] FILES = {
            "prompts/pipeline.yaml", "prompts/book.yaml", "prompts/rag.yaml"
    };

    /** TEXTS映射 */
    private static final Map<String, String> TEXTS = load();

    private PromptLibrary() {
    }

    /** 按 key 取静态提示词；缺失即抛（fail-fast）。 */
    public static String text(String key) {
        String value = TEXTS.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("提示词缺失: " + key);
        }
        return value;
    }

    /**
     * 创作类型 → 任务指令（Writer 与 FAST 旧入口共用同源，消除双份 switch 漂移 —— J-12）。
     * 返回值为纯任务文本，调用方负责拼 "【任务】\n" 前缀（与原两处输出逐字一致）。
     */
    public static String taskInstruction(String creationType) {
        String type = creationType == null ? "" : creationType;
        return switch (type) {
            case "续写" -> text("writer.task.continue");
            case "对话" -> text("writer.task.dialogue");
            case "情节" -> text("writer.task.plot");
            case "描写" -> text("writer.task.description");
            case "润色" -> text("writer.task.polish");
            case "灵感" -> text("writer.task.inspiration");
            default -> text("writer.task.default");
        };
    }

    /** 加载 */
    private static Map<String, String> load() {
        Map<String, String> merged = new HashMap<>();
        ClassLoader cl = PromptLibrary.class.getClassLoader();
        for (String file : FILES) {
            try (InputStream in = cl.getResourceAsStream(file)) {
                if (in == null) {
                    throw new IllegalStateException("提示词文件缺失: " + file);
                }
                Map<String, Object> parsed = new Yaml().load(new InputStreamReader(in, StandardCharsets.UTF_8));
                if (parsed == null || parsed.get("version") == null) {
                    throw new IllegalStateException("提示词文件缺少 version: " + file);
                }
                for (Map.Entry<String, Object> entry : parsed.entrySet()) {
                    if ("version".equals(entry.getKey()) || entry.getValue() == null) {
                        continue;
                    }
                    merged.put(entry.getKey(), String.valueOf(entry.getValue()));
                }
            } catch (Exception e) {
                throw new IllegalStateException("提示词文件加载失败: " + file, e);
            }
        }
        return Map.copyOf(merged);
    }
}