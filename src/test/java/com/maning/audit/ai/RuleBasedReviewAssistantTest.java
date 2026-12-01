package com.maning.audit.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 规则引擎单元测试
 *
 * <h2>为什么这块必须测</h2>
 *
 * <p>规则引擎是"AI 不可用时的兜底"，也是唯一能保证"同一份证据永远得到同样提示"的实现。
 * 它一旦出错，错的不是提示文案，而是<b>复核人看到的关注点</b> ——
 * 比如复印件没被提示核对原件，底稿就直接通过了。
 *
 * <p>所以每条规则都单独测，并且测三件事：
 * 命中（该提示的必须提示）、不误伤（不该提示的不能冒出来）、级别正确
 * （HIGH 和 INFO 混了，复核人会疲劳）。
 */
@DisplayName("准则规则引擎")
class RuleBasedReviewAssistantTest {

    private final RuleBasedReviewAssistant assistant = new RuleBasedReviewAssistant();

    /** 一个"各项都正常"的证据基线，各用例在此基础上改一两个字段 */
    private ReviewContext.ReviewContextBuilder base() {
        return ReviewContext.builder()
                .evidenceId(1L)
                .evidenceNo("EV20260001")
                .evidenceName("银行询证函回函")
                .evidenceTypeName("书证")
                .sourceTypeName("外部独立来源")
                .acquireMethodName("直接获取")
                .formTypeName("书面")
                .originalityName("原件")
                .controlEffective(true)
                .reliabilityCode(4)
                .reliabilityGrade("A")
                .projectRiskLevel(1)
                .currentLevel(1)
                .currentLevelName("详细复核")
                .hasAttachment(true)
                .rejectCount(0);
    }

    private List<ReviewHint> hints(ReviewContext ctx) {
        return assistant.suggest(ctx).getHints();
    }

    private boolean has(List<ReviewHint> hints, String kw) {
        return hints.stream().anyMatch(h -> h.getTitle().contains(kw) || h.getDetail().contains(kw));
    }

    @Nested
    @DisplayName("程序性硬伤")
    class Procedural {

        @Test
        @DisplayName("没有附件 -> HIGH")
        void noAttachment() {
            var h = hints(base().hasAttachment(false).build());
            assertThat(h).anyMatch(x -> "HIGH".equals(x.getLevel()) && x.getTitle().contains("附件"));
        }

        @Test
        @DisplayName("可靠性 D 级 -> HIGH，提示只能作线索")
        void lowReliability() {
            var h = hints(base().reliabilityCode(1).reliabilityGrade("D").build());
            assertThat(h).anyMatch(x -> "HIGH".equals(x.getLevel()) && x.getTitle().contains("D 级"));
        }

        @Test
        @DisplayName("可靠性 C 级 -> MEDIUM，提示补充佐证")
        void mediumReliability() {
            var h = hints(base().reliabilityCode(2).reliabilityGrade("C").build());
            assertThat(h).anyMatch(x -> "MEDIUM".equals(x.getLevel()) && x.getTitle().contains("C 级"));
        }

        @Test
        @DisplayName("可靠性 A/B 级不再提示证明力问题（不误伤）")
        void highReliabilityNoHint() {
            var h = hints(base().build());
            assertThat(has(h, "可靠性")).isFalse();
        }
    }

    @Nested
    @DisplayName("准则 1301 号五维度")
    class ReliabilityDimensions {

        @Test
        @DisplayName("复印件 -> 提示核对原件")
        void copyOriginality() {
            var h = hints(base().originalityName("复印件").build());
            assertThat(has(h, "复印件")).isTrue();
            assertThat(h).anyMatch(x -> x.getBasis().contains("1301"));
        }

        @Test
        @DisplayName("扫描件 -> 只给 INFO，不升级成关注点")
        void scannedIsInfoOnly() {
            var h = hints(base().originalityName("扫描件").build());
            assertThat(h).anyMatch(x -> "INFO".equals(x.getLevel()) && x.getTitle().contains("扫描件"));
            assertThat(h).noneMatch(x -> "HIGH".equals(x.getLevel()) && x.getTitle().contains("扫描件"));
        }

        @Test
        @DisplayName("管理层声明 -> 提示不能替代其他证据")
        void managementRepresentation() {
            var h = hints(base().sourceTypeName("管理层声明/口头答复").reliabilityCode(2).build());
            assertThat(has(h, "管理层声明")).isTrue();
            assertThat(h).anyMatch(x -> x.getBasis().contains("应用指南"));
        }

        @Test
        @DisplayName("内部证据 + 控制薄弱 -> 提示追加程序")
        void weakControl() {
            var h = hints(base().sourceTypeName("被审计单位内部生成").controlEffective(false).build());
            assertThat(has(h, "控制")).isTrue();
        }

        @Test
        @DisplayName("内部证据但控制有效 -> 不提示控制问题")
        void strongControlNoHint() {
            var h = hints(base().sourceTypeName("被审计单位内部生成").controlEffective(true).build());
            assertThat(has(h, "控制被评价为薄弱")).isFalse();
        }

        @Test
        @DisplayName("分析性复核 -> 提示预期值来源")
        void analyticalProcedure() {
            var h = hints(base().evidenceTypeName("分析性复核").build());
            assertThat(has(h, "预期值")).isTrue();
            assertThat(h).anyMatch(x -> x.getBasis().contains("1313"));
        }
    }

    @Nested
    @DisplayName("风险导向与流程历史")
    class RiskAndHistory {

        @Test
        @DisplayName("高风险项目 + 非 B 级以上证据 -> HIGH")
        void highRiskProjectWeakEvidence() {
            var h = hints(base().projectRiskLevel(3).reliabilityCode(2).build());
            assertThat(h).anyMatch(x -> "HIGH".equals(x.getLevel()) && x.getTitle().contains("高风险项目"));
        }

        @Test
        @DisplayName("高风险项目 + A 级证据 -> 不提示")
        void highRiskProjectStrongEvidence() {
            var h = hints(base().projectRiskLevel(3).reliabilityCode(4).build());
            assertThat(has(h, "高风险项目")).isFalse();
        }

        @Test
        @DisplayName("同一证据被驳回 2 次 -> HIGH，提示底稿质量")
        void rejectedTwice() {
            var h = hints(base().rejectCount(2).build());
            assertThat(h).anyMatch(x -> "HIGH".equals(x.getLevel()) && x.getTitle().contains("驳回"));
        }

        @Test
        @DisplayName("驳回 1 次 -> 只作 INFO 提醒")
        void rejectedOnce() {
            var h = hints(base().rejectCount(1).build());
            assertThat(h).anyMatch(x -> "INFO".equals(x.getLevel()) && x.getTitle().contains("打回"));
        }

        @Test
        @DisplayName("上一轮复核意见原文进入提示")
        void previousCommentQuoted() {
            var h = hints(base().recentComments(List.of("[一般复核] 回函金额与账面不符")).build());
            assertThat(h).anyMatch(x -> x.getDetail().contains("回函金额与账面不符"));
        }
    }

    @Nested
    @DisplayName("输出形态")
    class OutputShape {

        @Test
        @DisplayName("HIGH 排在 MEDIUM/INFO 之前")
        void sortedBySeverity() {
            var h = hints(base().hasAttachment(false).originalityName("扫描件").build());
            int firstHigh = -1, lastInfo = -1;
            for (int i = 0; i < h.size(); i++) {
                if ("HIGH".equals(h.get(i).getLevel()) && firstHigh < 0) firstHigh = i;
                if ("INFO".equals(h.get(i).getLevel())) lastInfo = i;
            }
            assertThat(firstHigh).isGreaterThanOrEqualTo(0);
            assertThat(firstHigh).isLessThan(lastInfo);
        }

        @Test
        @DisplayName("最多 6 条，避免提示面板变成一堵墙")
        void maxSixHints() {
            var h = hints(base()
                    .hasAttachment(false)
                    .reliabilityCode(1).reliabilityGrade("D")
                    .originalityName("复印件")
                    .sourceTypeName("管理层声明/口头答复")
                    .controlEffective(false)
                    .evidenceTypeName("分析性复核")
                    .projectRiskLevel(3)
                    .rejectCount(3)
                    .recentComments(List.of("上一轮意见"))
                    .build());
            assertThat(h).hasSizeLessThanOrEqualTo(6);
        }

        @Test
        @DisplayName("全部正常时给一句「未发现明显问题」，不返回空白")
        void nothingSuspicious() {
            var h = hints(base().currentLevel(0).build());
            assertThat(h).isNotEmpty();
            assertThat(has(h, "未发现")).isTrue();
        }

        @Test
        @DisplayName("空上下文不抛异常")
        void nullContextSafe() {
            assertThatCode(() -> assistant.suggest(null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("返回值带来源标识 RULE")
        void sourceIsRule() {
            assertThat(assistant.suggest(base().build()).getSource()).isEqualTo("RULE");
        }
    }
}
