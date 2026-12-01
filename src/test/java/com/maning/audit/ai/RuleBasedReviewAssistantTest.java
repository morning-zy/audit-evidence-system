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
        @DisplayName("最多 8 条，避免提示面板变成一堵墙")
        void maxHints() {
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
            assertThat(h).hasSizeLessThanOrEqualTo(8);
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

    /**
     * 复核意见起草。
     *
     * <p>这块的测试重点不是"文案好不好看"，而是三件事：
     * ① <b>三级不能写成一样</b>——三级复核的价值在于每级关注点不同，
     *    如果一级和三级生成同一段话，等于自己承认三个人做的是同一件事；
     * ② <b>低可靠性证据通过时必须有保留措辞</b>——否则底稿上会出现
     *    "可靠性 D 级…同意通过"这种自相矛盾的记录；
     * ③ <b>驳回时不能编造问题</b>——规则没判出硬伤，就不能凭空写一条，
     *    那是在替人撒谎。
     */
    @Nested
    @DisplayName("复核意见起草")
    class DraftComment {

        private ReviewComment draft(ReviewContext ctx, ReviewAction action) {
            return assistant.draftComment(ctx, action);
        }

        private String text(ReviewContext ctx, ReviewAction action) {
            return draft(ctx, action).getComment();
        }

        @Test
        @DisplayName("三级各说各的话，不重复")
        void differentPerLevel() {
            String l1 = text(base().currentLevel(1).build(), ReviewAction.APPROVE);
            String l2 = text(base().currentLevel(2).build(), ReviewAction.APPROVE);
            String l3 = text(base().currentLevel(3).build(), ReviewAction.APPROVE);

            assertThat(l1).contains("详细复核").contains("附件齐全").contains("部门经理");
            assertThat(l2).contains("一般复核").contains("账项").contains("主任会计师");
            assertThat(l3).contains("重点复核").contains("生效");

            assertThat(l1).isNotEqualTo(l2);
            assertThat(l2).isNotEqualTo(l3);
        }

        @Test
        @DisplayName("意见里带证据名称与编号，能直接落进底稿")
        void containsIdentity() {
            String c = text(base().build(), ReviewAction.APPROVE);
            assertThat(c).contains("银行询证函回函").contains("EV20260001");
        }

        @Test
        @DisplayName("A 级证据写成证明力充分")
        void highReliability() {
            assertThat(text(base().reliabilityGrade("A").build(), ReviewAction.APPROVE))
                    .contains("证明力充分");
        }

        @Test
        @DisplayName("C 级证据通过时必须带保留措辞，不能写成「证明力充分」")
        void lowReliabilitySoftened() {
            String c = text(base().reliabilityGrade("C").build(), ReviewAction.APPROVE);
            assertThat(c).contains("证明力有限").doesNotContain("证明力充分");
        }

        @Test
        @DisplayName("D 级证据要写明需其他证据印证")
        void veryLowReliability() {
            assertThat(text(base().reliabilityGrade("D").build(), ReviewAction.APPROVE))
                    .contains("须有其他证据相互印证");
        }

        @Test
        @DisplayName("事项风险点会进意见，说明已按风险作重点核对")
        void riskPointMentioned() {
            String c = text(base().riskPoint("存货计价可能存在高估").build(), ReviewAction.APPROVE);
            assertThat(c).contains("存货计价可能存在高估").contains("重点核对");
        }

        @Test
        @DisplayName("无风险点时不出现半句残留")
        void noRiskPointNoDangling() {
            String c = text(base().riskPoint(null).build(), ReviewAction.APPROVE);
            assertThat(c).doesNotContain("已针对事项风险点").doesNotContain("重点核对，");
        }

        @Test
        @DisplayName("驳回：把规则判出的硬伤写进理由")
        void rejectListsProblems() {
            // 无附件 → 规则判出 HIGH「未上传证据附件」
            String c = text(base().hasAttachment(false).build(), ReviewAction.REJECT);
            assertThat(c).contains("存在以下问题").contains("未上传证据附件").contains("重新提交");
        }

        @Test
        @DisplayName("驳回：没有硬伤时不编造问题")
        void rejectWithoutProblems() {
            String c = text(base().build(), ReviewAction.REJECT);
            assertThat(c).contains("未达到本级复核要求");
            assertThat(c).doesNotContain("存在以下问题");
        }

        @Test
        @DisplayName("两种动作产出的表态相反，不会写串")
        void oppositeStance() {
            String approve = text(base().currentLevel(1).build(), ReviewAction.APPROVE);
            String reject = text(base().currentLevel(1).build(), ReviewAction.REJECT);
            assertThat(approve).contains("同意通过");
            assertThat(reject).contains("重新提交").doesNotContain("同意通过");
        }

        @Test
        @DisplayName("空上下文不抛异常，返回空串")
        void nullSafe() {
            assertThat(draft(null, ReviewAction.APPROVE).getComment()).isEmpty();
        }

        @Test
        @DisplayName("返回值带来源标识，且未降级")
        void sourceIsRule() {
            ReviewComment c = draft(base().build(), ReviewAction.APPROVE);
            assertThat(c.getSource()).isEqualTo("RULE");
            assertThat(c.isDegraded()).isFalse();
        }

        @Test
        @DisplayName("正文长度控制在可接受范围（40–180 字），不写成小作文")
        void reasonableLength() {
            String c = text(base().riskPoint("存货计价可能存在高估").build(), ReviewAction.APPROVE);
            assertThat(c.length()).isBetween(40, 180);
        }
    }
}
