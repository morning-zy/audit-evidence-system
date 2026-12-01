package com.maning.audit.ai;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一条复核提示
 *
 * <p>结构刻意做成"结论 + 依据"两段：
 * 只给结论（"建议补充外部证据"）复核人不知道凭什么；
 * 只给依据（"准则 1301 号第三条（一）"）又不解决具体做什么。
 * 审计底稿的写法本来就是"事实 → 准则 → 动作"，这里照着底稿的口径来。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReviewHint {

    /** 提示级别：HIGH 建议处理 / MEDIUM 关注 / INFO 仅供参考 */
    private String level;

    /** 一句话结论，如"该证据为复印件，须核对原件" */
    private String title;

    /** 展开说明：为什么提示这个、涉及什么风险 */
    private String detail;

    /** 准则依据，如"准则 1301 号 第三条（五）"；无明确条款时写"审计实务" */
    private String basis;

    public static ReviewHint high(String title, String detail, String basis) {
        return new ReviewHint("HIGH", title, detail, basis);
    }

    public static ReviewHint medium(String title, String detail, String basis) {
        return new ReviewHint("MEDIUM", title, detail, basis);
    }

    public static ReviewHint info(String title, String detail, String basis) {
        return new ReviewHint("INFO", title, detail, basis);
    }
}
