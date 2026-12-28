package com.linpj.novel.create.common.utils;

/**
 * @author HL
 */
public class CommonHandle {
    /** 判断是否空 */
    public static boolean isNull(Object obj) {
        return obj == null;
    }

    /** 判断是否Reptile */
    public static boolean isReptile(int pageSize) {
        return pageSize > 50;
    }
}