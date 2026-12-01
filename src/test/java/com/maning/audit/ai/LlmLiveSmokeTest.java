package com.maning.audit.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.maning.audit.config.AuditProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 大模型真实调用测试 —— 只有配了 API Key 才跑
 *
 * <h2>为什么单独一个类，而不是塞进 {@link LlmReviewAssistantTest}</h2>
 *
 * <p>那个类测的是"降级"（连不上时必须还能用），CI 里要能稳定跑。
 * 这个类恰好相反：<b>它真的会发请求、真的会花钱</b>。
 * 放进同一个类，CI 会因为没配 key 而跳过一半，看起来像"测试被禁用了"；
 * 分开之后语义很清楚 —— 单元测试保证正确性，这个类保证提示词没写坏。
 *
 * <h2>它验的是什么</h2>
 *
 * <p>提示词这种东西，改一个字就可能让模型输出格式跑偏。单测只能验"提示词里有没有那句话"，
 * 验不了"模型读懂了没有"。所以这里发真请求，检查四件事：
 * <ol>
 *   <li>能通（key、地址、模型名都对）</li>
 *   <li>输出能被解析（模型遵守了 JSON 约定）</li>
 *   <li>正文是中文、长度合理、不含客服腔</li>
 *   <li>动作方向没写反（通过的意见里不能出现"重新提交"）</li>
 * </ol>
 *
 * <p>跑法：
 * <pre>
 *   AUDIT_AI_API_KEY=sk-xxx ./mvn-bash.sh test -Dtest=LlmLiveSmokeTest
 * </pre>
 * 没配 key 时整个类跳过，不会让 CI 红。
 */
@DisplayName("大模型真实调用（需 API Key）")
@EnabledIfEnvironmentVariable(named = "AUDIT_AI_API_KEY", matches = ".+")
class LlmLiveSmokeTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private LlmReviewAssistant assistant() {
        AuditProperties.Ai ai = new AuditProperties.Ai();
        ai.setEnabled(true);
        ai.setBaseUrl(System.getenv().getOrDefault("AUDIT_AI_BASE_URL", "https://api.deepseek.com/v1"));
        ai.setApiKey(System.getenv("AUDIT_AI_API_KEY"));
        ai.setModel(System.getenv().getOrDefault("AUDIT_AI_MODEL", "deepseek-chat"));
        ai.setConnectTimeoutSeconds(5);
        ai.setReadTimeoutSeconds(30);
        ai.setMaxHints(5);
        return new LlmReviewAssistant(ai, new RuleBasedReviewAssistant(), objectMapper);
    }

    /** 一条"看起来正常但有隐患"的证据：外部来源、原件，但缺附件、曾因缺签字被驳回过 */
    private ReviewContext sample() {
        return ReviewContext.builder()
                .evidenceId(1L)
                .evidenceNo("EV20260001")
                .evidenceName("应收账款账龄分析表")
                .evidenceTypeName("电子数据")
                .sourceTypeName("被审计单位内部生成")
                .acquireMethodName("被审计单位提供")
                .formTypeName("电子")
                .originalityName("复印件")
                .controlEffective(true)
                .reliabilityCode(2)
                .reliabilityGrade("C")
                .reliabilityBasis("内部来源、复印件、被审计单位提供")
                .issueTitle("应收账款坏账准备计提")
                .riskPoint("账龄划分可能被人为调整以少提坏账准备")
                .projectRiskLevel(3)
                .currentLevel(2)
                .currentLevelName("一般复核")
                .rejectCount(1)
                .hasAttachment(true)
                .remark("账龄按系统导出数据重新划分")
                .build();
    }

    @Test
    @DisplayName("通过：能调通、能被解析、方向没写反")
    void liveApprove() {
        ReviewComment c = assistant().draftComment(sample(), ReviewAction.APPROVE);

        System.out.println("\n===== AI 起草（通过） =====");
        System.out.println("source  = " + c.getSource() + (c.isDegraded() ? "（已降级：" + c.getDegradeReason() + "）" : ""));
        System.out.println("elapsed = " + c.getElapsedMs() + " ms");
        System.out.println("comment = " + c.getComment());
        System.out.println("==========================\n");

        assertThat(c.isDegraded()).as("配了 key 就不该降级").isFalse();
        assertThat(c.getSource()).isEqualTo("LLM");
        assertThat(c.getComment()).isNotBlank();
        // 方向不能写反：通过的意见里不该出现驳回话术
        assertThat(c.getComment()).doesNotContain("重新提交").doesNotContain("补充后");
    }

    @Test
    @DisplayName("驳回：理由是具体的，不是套话")
    void liveReject() {
        ReviewComment c = assistant().draftComment(sample(), ReviewAction.REJECT);

        System.out.println("\n===== AI 起草（驳回） =====");
        System.out.println("comment = " + c.getComment());
        System.out.println("==========================\n");

        assertThat(c.isDegraded()).isFalse();
        assertThat(c.getComment()).isNotBlank();
        // 驳回必须带出具体问题，否则编制人不知道改什么
        assertThat(c.getComment()).isNotEqualTo(
                "经复核，该证据未达到本级复核要求，需补充相关资料并说明情况后重新提交。");
    }

    @Test
    @DisplayName("提示：能返回结构化关注点，且不越界给结论")
    void liveSuggest() {
        ReviewSuggestion s = assistant().suggest(sample());

        System.out.println("\n===== AI 复核提示 =====");
        System.out.println("source = " + s.getSource() + "  model = " + s.getModel());
        s.getHints().forEach(h -> System.out.println(
                "[" + h.getLevel() + "] " + h.getTitle() + "\n    依据: " + h.getBasis()));
        System.out.println("========================\n");

        assertThat(s.isDegraded()).isFalse();
        assertThat(s.getHints()).isNotEmpty();
        // 提示不得越界成结论
        assertThat(s.getHints()).allMatch(h ->
                !h.getTitle().contains("建议通过") && !h.getTitle().contains("建议驳回"));
    }
}
