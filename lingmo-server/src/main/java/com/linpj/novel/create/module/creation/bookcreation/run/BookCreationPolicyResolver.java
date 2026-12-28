package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.ChapterRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.FallbackReason;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.Level;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.RolePolicy;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.Objects;
import java.util.Set;

/** 书籍创建策略解析器 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationPolicyResolver {
    /** POLICYKEY */
    private static final String POLICY_KEY = "executionPolicy";
    // 网关完成快照、代次与工具适配后，才由服务端登记对应角色。
    private static final Set<ChapterRole> ADAPTED_ROLES = Set.of();

    /** 是否autonomous启用 */
    private final boolean autonomousEnabled;

    public BookCreationPolicyResolver(@Value("${novel.book-creation.autonomous-enabled:false}") boolean autonomousEnabled) {
        this.autonomousEnabled = autonomousEnabled;
    }

    /** 解析新建运行 */
    public BookRunPolicy resolveForNewRun(BookExecutionMode executionMode, CreationMode mode) {
        BookExecutionMode actualMode = Objects.requireNonNullElse(executionMode, BookExecutionMode.WORKFLOW);
        requireModeAvailable(actualMode);
        return resolveChapterPolicy(actualMode, Objects.requireNonNullElse(mode, CreationMode.STANDARD), ADAPTED_ROLES);
    }

    /** 确保模式Available */
    public void requireModeAvailable(BookExecutionMode mode) {
        if (mode == BookExecutionMode.AUTONOMOUS && !autonomousEnabled) {
            throw new BusinessException(ErrorCode.FORBIDDEN_ERROR, "整书自主创作未启用");
        }
    }

    /** 读取Stored */
    public BookRunPolicy readStored(BookExecutionMode executionMode, CreationMode mode, JsonObject permissions) {
        BookExecutionMode storedMode = Objects.requireNonNullElse(executionMode, BookExecutionMode.WORKFLOW);
        if (permissions == null || !permissions.has(POLICY_KEY)) {
            return resolve(storedMode, mode, Set.of(), FallbackReason.HISTORICAL_POLICY_MISSING);
        }
        try {
            BookRunPolicy policy = JsonUtil.fromJson(permissions.get(POLICY_KEY).toString(), BookRunPolicy.class);
            if (policy != null && policy.executionMode() == storedMode && policy.mode() == mode) {
                return policy;
            }
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书执行策略快照格式无效");
        }
        throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书执行策略快照与任务不一致");
    }

    /** 执行策略 */
    public static JsonObject withExecutionPolicy(JsonObject permissions, BookRunPolicy policy) {
        JsonObject result = permissions == null ? new JsonObject() : permissions.deepCopy();
        result.add(POLICY_KEY, JsonParser.parseString(JsonUtil.toJson(Objects.requireNonNull(policy))));
        return result;
    }

    /** 解析章节策略 */
    static BookRunPolicy resolveChapterPolicy(BookExecutionMode executionMode, CreationMode mode, Set<ChapterRole> adapted) {
        return resolve(executionMode, mode, adapted, FallbackReason.ADAPTER_NOT_READY);
    }

    /** 解析 */
    private static BookRunPolicy resolve(BookExecutionMode executionMode, CreationMode mode, Set<ChapterRole> adapted,
                                         FallbackReason fallback) {
        var roles = new EnumMap<ChapterRole, RolePolicy>(ChapterRole.class);
        for (ChapterRole role : ChapterRole.forMode(mode)) {
            roles.put(role, rolePolicy(executionMode, role, adapted, fallback));
        }
        return new BookRunPolicy(executionMode, mode, roles);
    }

    /** 角色策略 */
    private static RolePolicy rolePolicy(BookExecutionMode executionMode, ChapterRole role, Set<ChapterRole> adapted,
                                         FallbackReason fallback) {
        if (executionMode == BookExecutionMode.WORKFLOW || role == ChapterRole.POLISHER) {
            return new RolePolicy(Level.L1, Level.L1, null, 0, 0);
        }
        if (!adapted.contains(role)) {
            return new RolePolicy(Level.L2, Level.L1, fallback, 0, 0);
        }
        return switch (role) {
            case PLANNER -> new RolePolicy(Level.L2, Level.L2, null, 4, 30_000);
            case WRITER -> new RolePolicy(Level.L2, Level.L2, null, 5, 60_000);
            case CRITIC -> new RolePolicy(Level.L2, Level.L2, null, 8, 60_000);
            case POLISHER -> throw new IllegalStateException("Polisher 没有 L2 执行路径");
        };
    }
}
