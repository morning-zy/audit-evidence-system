package com.maning.audit.ai;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 复核助手输出
 *
 * <h2>为什么必须带 source / degraded / disclaimer 三个字段</h2>
 *
 * <p>审计场景对"这段文字是谁写的"极其敏感。同样的提示，来自规则引擎和来自大模型，
 * 复核人的采信程度完全不同；模型调用失败降级到规则时，如果不告知，
 * 复核人会以为自己看到的是模型结论 —— 这在底稿里等同于虚假记录。
 *
 * <p>所以输出里固定带三样东西：
 * <ul>
 *   <li>{@code source}：RULE（本地规则）/ LLM（大模型）</li>
 *   <li>{@code degraded} + {@code degradeReason}：是否降级、为什么降级</li>
 *   <li>{@code disclaimer}：免责声明 —— 提示不构成审计结论，须由复核人职业判断</li>
 * </ul>
 *
 * <p>这也是"AI 可用于审计、但不能替代审计"这条底线的工程表达：
 * 系统只提供线索，签字负责的永远是人。
 */
@Data
public class ReviewSuggestion {

    /** 生成来源：RULE / LLM */
    private String source;

    /** 实际使用的模型名；规则引擎为 null */
    private String model;

    /** 是否发生降级（LLM 失败回落到规则） */
    private boolean degraded;

    /** 降级原因，未降级为 null */
    private String degradeReason;

    /** 提示列表，按级别从高到低排列 */
    private List<ReviewHint> hints = new ArrayList<>();

    /** 是否命中缓存（避免重复调用模型，也便于前端标注"这是缓存结果"） */
    private boolean cached;

    /** 生成耗时（毫秒） */
    private long elapsedMs;

    private String disclaimer = "以上内容由系统依据证据事实与审计准则自动生成，仅供复核参考，不构成审计结论；"
            + "复核人须结合专业判断独立作出决定并对其负责。";

    public static ReviewSuggestion ofRule(List<ReviewHint> hints, long elapsedMs) {
        ReviewSuggestion s = new ReviewSuggestion();
        s.setSource("RULE");
        s.setHints(hints);
        s.setElapsedMs(elapsedMs);
        return s;
    }

    public static ReviewSuggestion ofLlm(List<ReviewHint> hints, String model, long elapsedMs) {
        ReviewSuggestion s = new ReviewSuggestion();
        s.setSource("LLM");
        s.setModel(model);
        s.setHints(hints);
        s.setElapsedMs(elapsedMs);
        return s;
    }
}
