package com.maning.audit.ai;

/**
 * 复核助手能力接口
 *
 * <p>两个实现，职责分明：
 * <ul>
 *   <li>{@link RuleBasedReviewAssistant} —— 准则规则引擎，零依赖、可复现</li>
 *   <li>{@link LlmReviewAssistant} —— 大模型实现，内部持有规则引擎做降级</li>
 * </ul>
 * 用接口而不是直接调某个实现，是为了让"用不用大模型"变成配置问题（{@code audit.ai.enabled}），
 * 而不是改代码。演示环境没有 API key 时，业务功能不受影响。
 */
public interface ReviewAssistant {

    /** 实现标识：RULE / LLM，写进返回值便于追溯"这条提示是谁生成的" */
    String source();

    /**
     * 生成复核提示
     *
     * @param context 证据事实快照（不含任何用户输入的自然语言指令，防止提示词注入）
     * @return 提示结果；实现内部失败时必须降级返回而非抛异常 ——
     *         复核流程不能因为"AI 挂了"而卡住，这与审计系统"业务优先"的原则一致
     */
    ReviewSuggestion suggest(ReviewContext context);
}
