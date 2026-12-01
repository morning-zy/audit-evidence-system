package com.maning.audit.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.maning.audit.ai.LlmReviewAssistant;
import com.maning.audit.ai.ReviewAssistant;
import com.maning.audit.ai.RuleBasedReviewAssistant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * AI 复核助手装配
 *
 * <h2>为什么用 @Bean 手写装配，而不是给两个实现各加 @Component + @Primary</h2>
 *
 * <p>这是个"二选一 + 装饰"的装配，不是"两个候选随便挑一个"：
 * <ul>
 *   <li>关闭或没配 key → 直接用规则引擎</li>
 *   <li>开启且有 key → 用大模型，<b>内部持有</b>规则引擎做降级</li>
 * </ul>
 * 用 @ConditionalOnProperty 只能表达"开/关"，表达不了"开启时把规则引擎作为降级依赖注入"。
 * 在一个 @Bean 方法里写清楚，这段装配逻辑比散布在注解上更好读。
 *
 * <p>另外一个实际考虑：开启但 key 为空是配置错误，这里选择"降级并打警告"而不是
 * 启动失败 —— 使用者少配一个环境变量不该让整个系统起不来。
 */
@Slf4j
@Configuration
public class AiConfig {

    @Bean
    public ReviewAssistant reviewAssistant(AuditProperties props, ObjectMapper objectMapper) {
        AuditProperties.Ai ai = props.getAi();
        RuleBasedReviewAssistant rule = new RuleBasedReviewAssistant();

        if (!ai.isEnabled()) {
            log.info("AI 复核助手：规则引擎模式（audit.ai.enabled=false）");
            return rule;
        }
        if (!StringUtils.hasText(ai.getApiKey())) {
            log.warn("AI 复核助手：已开启但未配置 api-key，降级为规则引擎");
            return rule;
        }
        log.info("AI 复核助手：大模型模式（model={}, baseUrl={}），失败自动降级规则引擎",
                ai.getModel(), ai.getBaseUrl());
        return new LlmReviewAssistant(ai, rule, objectMapper);
    }
}
