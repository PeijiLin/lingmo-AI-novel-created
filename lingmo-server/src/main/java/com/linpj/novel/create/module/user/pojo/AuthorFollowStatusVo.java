package com.linpj.novel.create.module.user.pojo;

import lombok.Data;

import java.io.Serializable;

/** 作者关注状态（T11）：当前用户是否已关注 + 该作者粉丝总数。 */
@Data
public class AuthorFollowStatusVo implements Serializable {
    private boolean following;
    private long followerCount;
}
