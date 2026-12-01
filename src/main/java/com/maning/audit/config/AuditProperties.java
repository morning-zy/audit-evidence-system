package com.maning.audit.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 业务配置属性绑定
 *
 * <p>用 @ConfigurationProperties 而不是到处写 @Value：
 * ① 配置项有类型、有默认值、IDE 能补全
 * ② 成组配置放一起，比散落 10 个 @Value 好维护
 */
@Data
@Component
@ConfigurationProperties(prefix = "audit")
public class AuditProperties {

    private Jwt jwt = new Jwt();
    private Cache cache = new Cache();
    private FileConfig file = new FileConfig();
    private Ai ai = new Ai();

    @Data
    public static class Jwt {
        private String secret;
        /** 过期时间（分钟） */
        private Long expireMinutes = 120L;
        private String header = "Authorization";
        private String prefix = "Bearer ";
    }

    @Data
    public static class Cache {
        private String projectStatKey = "audit:stat:project:";
        private Long projectStatTtl = 300L;
        /** AI 复核提示缓存 key 前缀 */
        private String aiReviewKey = "audit:ai:review:";
        /** AI 复核提示缓存时长（秒）——模型调用有成本，同一状态重复点击没必要重算 */
        private Long aiReviewTtl = 600L;
    }

    @Data
    public static class FileConfig {
        private String uploadDir;
    }

    /**
     * AI 复核助手配置
     *
     * <p><b>默认关闭</b>，而不是"默认开启、没 key 就报错"。理由有三：
     * <ol>
     *   <li>克隆项目的人不该为了跑通业务被迫去申请 API key</li>
     *   <li>模型的输出不可复现，审计底稿更信任规则引擎的确定性结论</li>
     *   <li>调用会产生费用，默认关掉是成本意识</li>
     * </ol>
     * 关闭时自动使用 {@link com.maning.audit.ai.RuleBasedReviewAssistant}，
     * 功能完整可用，只是提示不如模型丰富。
     *
     * <p>开启方式：环境变量 {@code AUDIT_AI_ENABLED=true} + {@code AUDIT_AI_API_KEY=xxx}，
     * 兼容任何 OpenAI 协议的服务（DeepSeek / 通义 / Kimi / 本地 Ollama）。
     */
    @Data
    public static class Ai {
        private boolean enabled = false;
        /** 兼容 OpenAI 协议的服务地址（不带 /chat/completions） */
        private String baseUrl = "https://api.deepseek.com/v1";
        private String apiKey;
        private String model = "deepseek-chat";
        /** 连接超时（秒）——超过就当网络不可用，快速降级 */
        private int connectTimeoutSeconds = 3;
        /** 读超时（秒）——审计提示属于交互式请求，等太久不如先给规则结果 */
        private int readTimeoutSeconds = 20;
        /** 最多保留几条提示 */
        private int maxHints = 5;
    }
}
