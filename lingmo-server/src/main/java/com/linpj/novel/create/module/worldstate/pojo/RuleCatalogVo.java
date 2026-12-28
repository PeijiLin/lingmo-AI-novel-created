package com.linpj.novel.create.module.worldstate.pojo;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 规则目录条目（T14）：供治理页豁免表单下拉选择，替代手填规则 ID。
 * 数据源为 RuleChecker 注册表（与校验执行同源，不漂移）。
 */
@Data
public class RuleCatalogVo implements Serializable {
    /** ID */
    private String id;
    /** 描述 */
    private String description;
    /** severity */
    private String severity;
    /** 阶段列表 */
    private List<String> stages;
}
