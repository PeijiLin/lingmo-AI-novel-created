package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.common.utils.JsonUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Badcase 文件持久化（Task 10 切片 3）：JSONL 追加落盘（与黄金数据集同格式，
 * 可直接合并回灌数据集文件），case id 去重防双写，人工裁定期望可覆盖实际值
 * （characterization 导出行是"当前行为钉子"，人工裁定行才是"应有行为钉子"）。
 * 写操作同步串行化（单机回灌流足够；多实例部署时以文件系统外队列替代）。
 */
public final class BadCaseFileStore {

    /** 文件 */
    private final Path file;

    public BadCaseFileStore(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    /** 记录一条已导出的 Badcase 行（去重后追加）。返回是否新增。 */
    public synchronized boolean record(String jsonLine) {
        GoldenCase parsed;
        try {
            parsed = JsonUtil.fromJson(jsonLine, GoldenCase.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Badcase 行不可解析: " + e.getMessage(), e);
        }
        if (parsed == null || parsed.id() == null || parsed.id().isBlank()) {
            throw new IllegalArgumentException("Badcase 行缺少 case id");
        }
        if (contains(parsed.id())) {
            return false;
        }
        appendLine(jsonLine.trim());
        return true;
    }

    /** 以人工裁定期望记录：期望取裁定值（而非实际报告的 characterization 值）。 */
    public synchronized boolean record(GoldenCase original, ReviewReport actualReport,
                                       GoldenCase.Expectations humanVerdict) {
        GoldenCase verdictCase = new GoldenCase(original.id(), original.draft(), humanVerdict);
        return record(JsonUtil.toJson(verdictCase));
    }

    /** 批量入仓基线 Badcase 行：仅追加 id 未存在者，返回新增条数。 */
    public synchronized int persistLines(List<String> lines) {
        int added = 0;
        for (String line : lines) {
            if (record(line)) {
                added++;
            }
        }
        return added;
    }

    public synchronized boolean contains(String caseId) {
        return loadAll().stream().anyMatch(c -> caseId.equals(c.id()));
    }

    /** 读取全部已持久化用例（文件不存在返回空列表）。 */
    public synchronized List<GoldenCase> loadAll() {
        if (!Files.exists(file)) {
            return List.of();
        }
        try (InputStream in = Files.newInputStream(file)) {
            return GoldenDataset.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Badcase 文件读取失败: " + file, e);
        }
    }

    /** 追加行 */
    private void appendLine(String line) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("Badcase 文件追加失败: " + file, e);
        }
    }
}
