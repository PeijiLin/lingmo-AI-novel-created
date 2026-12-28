package com.linpj.novel.create.module.book.pojo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * @author HL
 */
@Data
public class BookInfoListVo implements Serializable {

    /** ID */
    private Long id;

    /**
     * 作品方向（男频 / 女频 / 自定义）
     */
    private String workDirection;

    /**
     * 分类ID
     */
    private Long categoryId;

    /**
     * 分类名称
     */
    private String categoryName;

    /**
     * 封面图片URL
     */
    private String picUrl;

    /**
     * 书籍名称
     */
    private String bookName;

    /**
     * 作者ID
     */
    private Long authorId;

    /**
     * 作者名称
     */
    private String authorName;

    /**
     * 当前登录用户是否本书作者（后端按登录态计算；前端据此展示创作/导出等作者专属入口，
     * 不依赖前端本地 authorId）。游客与非作者为 false。
     */
    private Boolean owned;

    /**
     * 书籍描述
     */
    private String bookDesc;

    /**
     * 总分:10，真实评分 = score/10
     */
    private Integer score;

    /**
     * 0-连载中 1-已完结
     */
    private Integer bookStatus;

    /**
     * 访问次数
     */
    private Long visitCount;

    /**
     * 窗口内阅读量（T9 日/周榜专用，总榜为 null，前端回退展示 visitCount）
     */
    private Long periodVisits;

    /**
     * 字数统计
     */
    private Integer wordCount;

    /**
     * 评论数量
     */
    private Integer commentCount;

    /**
     * 最新章节ID
     */
    private Long lastChapterId;

    /**
     * 最新章节名称
     */
    private String lastChapterName;

    /**
     * 最新章节更新时间
     */
    private Date lastChapterUpdateTime;

    /**
     * 1-收费 0-免费
     */
    private Integer isVip;

    /**
     * 创建时间
     */
    private Date createTime;

    /** 标签列表 */
    private List<String> tags;

}
