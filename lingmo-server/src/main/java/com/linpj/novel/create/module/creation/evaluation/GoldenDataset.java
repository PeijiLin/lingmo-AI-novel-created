package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.common.utils.JsonUtil;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 黄金数据集加载（JSONL：一行一条 GoldenCase，空行与 # 注释行跳过）。
 * 严格模式：坏行抛带行号的 IllegalArgumentException——数据集是版本化资产，
 * 静默跳过坏行会让基线悄悄缩水。默认数据集在 classpath:/evaluation/golden-cases.jsonl。
 */
public final class GoldenDataset {

    /** DEFAULTRESOURCE */
    public static final String DEFAULT_RESOURCE = "/evaluation/golden-cases.jsonl";

    private GoldenDataset() {
    }

    /** 加载默认值 */
    public static List<GoldenCase> loadDefault() {
        InputStream in = GoldenDataset.class.getResourceAsStream(DEFAULT_RESOURCE);
        if (in == null) {
            throw new IllegalStateException("黄金数据集资源缺失: " + DEFAULT_RESOURCE);
        }
        try (in) {
            return load(in);
        } catch (IOException e) {
            throw new IllegalStateException("黄金数据集读取失败", e);
        }
    }

    /** 加载 */
    public static List<GoldenCase> load(InputStream in) throws IOException {
        List<GoldenCase> cases = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                try {
                    GoldenCase parsed = JsonUtil.fromJson(trimmed, GoldenCase.class);
                    if (parsed == null || parsed.id() == null || parsed.id().isBlank()) {
                        throw new IllegalArgumentException("缺少 case id");
                    }
                    cases.add(parsed);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(
                            "黄金数据集第 " + lineNo + " 行解析失败: " + e.getMessage(), e);
                }
            }
        }
        return cases;
    }
}
