package com.campusvoice.constant;

/** 预置分类标签 ID */
public final class TagConstant {
    public static final int TEACHING = 1;
    public static final int LOGISTICS = 2;
    public static final int FACILITY = 3;
    public static final int SAFETY = 4;
    public static final int OTHER = 5;

    private TagConstant() {}

    /** 分类名 -> ID，未匹配返回 OTHER */
    public static int idByName(String name) {
        if (name == null) return OTHER;
        return switch (name.trim()) {
            case "教学" -> TEACHING;
            case "后勤" -> LOGISTICS;
            case "设施" -> FACILITY;
            case "安全" -> SAFETY;
            default -> OTHER;
        };
    }
}
