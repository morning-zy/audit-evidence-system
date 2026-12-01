package com.maning.audit.service;

import com.maning.audit.ai.ReviewAction;
import com.maning.audit.ai.ReviewComment;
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

    /**
     * 起草一段复核意见
     *
     * <p>与 {@link #suggest} 的区别：提示是"告诉你该看什么"，意见是"替你把话写出来"。
     * 前者人看完还得自己动手，后者改两个字就能提交 —— 真正省的是手工活。
     *
     * <p>权限口径与 {@link #suggest} 完全一致（能复核这一级才能起草），
     * 但<b>不做缓存</b>：意见是要被人反复改写的东西，缓存会让"改了两个字再生成"拿到同一段旧话。
     *
     * @param evidenceId 证据 ID
     * @param action     人已经选定的动作（通过 / 驳回），不由模型推断
     */
    ReviewComment draftComment(Long evidenceId, ReviewAction action);
}
