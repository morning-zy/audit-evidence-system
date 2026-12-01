package com.maning.audit.ai;

/**
 * 复核动作 —— 起草复核意见时，"往哪个方向写"
 *
 * <p>用枚举而不是 String：这个值决定提示词走向和模板分支，
 * 传错一个字母就会生成一段意思相反的意见（把"同意通过"写进驳回里），
 * 而这种错误在前后端联调时不会报错，只会安静地出现在底稿上。
 */
public enum ReviewAction {

    /** 本级复核通过 */
    APPROVE("通过", "同意"),

    /** 本级复核驳回 */
    REJECT("驳回", "不同意");

    private final String desc;
    private final String stance;

    ReviewAction(String desc, String stance) {
        this.desc = desc;
        this.stance = stance;
    }

    public String getDesc() {
        return desc;
    }

    /** 意见正文里的表态用词 */
    public String getStance() {
        return stance;
    }

    /**
     * 解析前端传入的动作。
     *
     * @throws IllegalArgumentException 非法值直接抛，由 Controller 转成 400 ——
     *         宁可报错也不默认成 APPROVE，那等于"点驳回却生成了通过的意见"
     */
    public static ReviewAction of(String code) {
        if (code == null) {
            throw new IllegalArgumentException("缺少 action 参数");
        }
        return switch (code.trim().toUpperCase()) {
            case "APPROVE" -> APPROVE;
            case "REJECT" -> REJECT;
            default -> throw new IllegalArgumentException("非法 action 参数: " + code);
        };
    }
}
