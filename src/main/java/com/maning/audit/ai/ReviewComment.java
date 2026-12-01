package com.maning.audit.ai;

import lombok.Data;

/**
 * AI 起草的复核意见
 *
 * <h2>它和 {@link ReviewSuggestion} 的区别（这个区别是整个设计的核心）</h2>
 *
 * <p>{@code ReviewSuggestion} 是"告诉你该看什么"，人看完还得自己动手；
 * {@code ReviewComment} 是"替你把话说出来"，人只需要改两个字就能提交。
 * 前者是提示，后者是草稿 —— <b>只有后者才真正省事</b>。
 *
 * <h2>但"替人写"和"替人决定"必须分开</h2>
 *
 * <p>这里有一条容易被含糊过去的边界：
 * <ul>
 *   <li><b>通过还是驳回，是人已经决定了的</b> —— 他点了按钮才会调这个接口，
 *       接口参数里有 {@code action}。模型不知道、也不决定走哪条路</li>
 *   <li><b>措辞和依据，是模型可以帮忙的</b> —— "经复核，取证程序完整，符合准则 1301 号要求"
 *       这种话属于文字工作，交给模型没有任何独立性风险</li>
 * </ul>
 *
 * <p>所以提示词里明确禁止模型评价"该不该通过"，它只能顺着人已经选定的动作把理由写清楚。
 * 这和 {@code ReviewSuggestion} 里"禁止输出通过/驳回"是同一条原则的两种表达。
 *
 * <h2>为什么返回值仍然带 source / degraded</h2>
 *
 * <p>因为这段文字会被人直接贴进 {@code evidence_flow}，成为审计底稿的一部分。
 * 底稿里的一句话是谁写的，决定了它的采信方式：模型写的要核对，规则拼的可以直接用。
 * 不标注来源，等于让人对一段来历不明的话签字。
 */
@Data
public class ReviewComment {

    /** 复核意见草稿，可直接写入意见框 */
    private String comment;

    /** 生成来源：RULE / LLM */
    private String source;

    /** 实际使用的模型名；规则引擎为 null */
    private String model;

    /** 是否降级（模型不可用，回落模板） */
    private boolean degraded;

    /** 降级原因 */
    private String degradeReason;

    /** 生成耗时（毫秒） */
    private long elapsedMs;

    /** 前端展示用的提示，不进正文 —— 正文要干净，才像人写的 */
    private String notice = "草稿由系统依据证据事实生成，请核对后再提交；复核意见的责任由签字人承担。";

    public static ReviewComment ofRule(String comment, long elapsedMs) {
        ReviewComment c = new ReviewComment();
        c.setSource("RULE");
        c.setComment(comment);
        c.setElapsedMs(elapsedMs);
        return c;
    }

    public static ReviewComment ofLlm(String comment, String model, long elapsedMs) {
        ReviewComment c = new ReviewComment();
        c.setSource("LLM");
        c.setModel(model);
        c.setComment(comment);
        c.setElapsedMs(elapsedMs);
        return c;
    }
}
