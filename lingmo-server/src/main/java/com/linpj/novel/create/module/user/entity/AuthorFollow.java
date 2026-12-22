package com.linpj.novel.create.module.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 作者关注关系（T11）：一行 = 一个用户对一位作者的关注，天然幂等（唯一键兜底）。
 */
@Data
@TableName(value = "author_follow")
public class AuthorFollow implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long followerUserId;

    private Long authorId;

    private Date createTime;

    private static final long serialVersionUID = 1L;
}
