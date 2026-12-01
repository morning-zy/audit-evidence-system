package com.maning.audit.service;

import com.maning.audit.ai.ReviewSuggestion;

/**
 * AI 复核助手服务
 *
 * <p>职责边界：只负责"把事实取全、把权限控住、把结果缓存好"，
 * 不负责"怎么生成提示" —— 那是 {@link com.maning.audit.ai.ReviewAssistant} 的事。
 * 这样换模型、改规则都不用碰这一层。
 */
public interface ReviewAssistService {

    /**
     * 生成某条证据的复核提示
     *
     * @param evidenceId 证据 ID
     * @return 提示结果（含生成来源、是否降级、是否命中缓存）
     */
    ReviewSuggestion suggest(Long evidenceId);
}
