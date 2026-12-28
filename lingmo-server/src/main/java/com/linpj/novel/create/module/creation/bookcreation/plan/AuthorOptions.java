package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.user.pojo.AuthorOption;
import com.linpj.novel.create.common.utils.JsonUtil;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 问询决策卡的选项契约：2–4 项、稳定 id、至多一个推荐。
 *
 * <p>导演载荷、落库 JSON 与前端回传共用这一套校验，避免模型输出与作者选择各校验一份。
 */
public final class AuthorOptions {
    /** MIN */
    public static final int MIN = 2;
    /** MAX */
    public static final int MAX = 4;
    /** MAXLABEL */
    public static final int MAX_LABEL = 80;
    /** MAXDESCRIPTION */
    public static final int MAX_DESCRIPTION = 200;
    /** OTHER */
    public static final String OTHER = "other";
    /** ID */
    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9_]{0,31}$");
    /** LIST列表 */
    private static final Type LIST = new TypeToken<List<AuthorOption>>() {}.getType();

    private AuthorOptions() {}

    /** 校验导演载荷中的 options 数组并返回解析结果；null 表示旧式自由文本。 */
    public static List<AuthorOption> validateAndParse(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonArray()) {
            throw invalid("选项必须是数组");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() < MIN || array.size() > MAX) {
            throw invalid("选项数量必须在 " + MIN + " 到 " + MAX + " 之间");
        }
        List<AuthorOption> options = new ArrayList<>(array.size());
        Set<String> ids = new HashSet<>();
        int recommended = 0;
        for (JsonElement item : array) {
            if (item == null || !item.isJsonObject()) {
                throw invalid("选项必须是对象");
            }
            JsonObject object = item.getAsJsonObject();
            String id = string(object, "id");
            String label = string(object, "label");
            String description = string(object, "description");
            if (id == null || !ID.matcher(id).matches() || OTHER.equals(id)) {
                throw invalid("选项 id 无效");
            }
            if (!ids.add(id)) {
                throw invalid("选项 id 重复");
            }
            if (label == null || label.isBlank() || label.length() > MAX_LABEL) {
                throw invalid("选项标题无效");
            }
            if (description != null && description.length() > MAX_DESCRIPTION) {
                throw invalid("选项说明过长");
            }
            Boolean picked = bool(object, "recommended");
            if (Boolean.TRUE.equals(picked)) {
                recommended++;
            }
            options.add(new AuthorOption(id, label, description, picked));
        }
        if (recommended > 1) {
            throw invalid("至多只能推荐一个选项");
        }
        return options;
    }

    /** 读取已落库的 options JSON；空或损坏按旧式自由文本处理，避免时间线因历史数据失败。 */
    public static List<AuthorOption> parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<AuthorOption> options = JsonUtil.fromJson(json, LIST);
            return options == null || options.isEmpty() ? null : options;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 查找 */
    public static AuthorOption find(List<AuthorOption> options, String id) {
        if (options == null || id == null) {
            return null;
        }
        return options.stream().filter(option -> id.equals(option.id())).findFirst().orElse(null);
    }

    /** 字符串 */
    private static String string(JsonObject object, String field) {
        if (!object.has(field) || object.get(field).isJsonNull()) {
            return null;
        }
        JsonElement value = object.get(field);
        return value.isJsonPrimitive() ? value.getAsString() : null;
    }

    /** 布尔 */
    private static Boolean bool(JsonObject object, String field) {
        if (!object.has(field) || object.get(field).isJsonNull()) {
            return null;
        }
        JsonElement value = object.get(field);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : null;
    }

    /** 无效 */
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }
}
