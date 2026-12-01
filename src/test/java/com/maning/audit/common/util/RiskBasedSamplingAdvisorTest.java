package com.maning.audit.common.util;

import com.maning.audit.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 风险导向抽样参数建议 —— 单元测试
 *
 * <h2>测什么</h2>
 *
 * <p>这个类没有复杂算法（算法在 {@link SamplingCalculator} 里已经测过了），
 * 它的价值在于<b>规则与准则口径一致</b>。所以测试的重点是：
 * <ol>
 *   <li>三档风险给出的参数是否符合"风险越高取证越充分"的单调性</li>
 *   <li>建议的样本量与直接调采样引擎算出来的是否一致（不能有两份公式）</li>
 *   <li>边界：预期偏差率已经达到可容忍水平时必须拒绝，而不是给一个荒谬的样本量</li>
 * </ol>
 */
@DisplayName("风险导向抽样建议")
class RiskBasedSamplingAdvisorTest {

    @Nested
    @DisplayName("三档风险的参数口径")
    class RiskLevels {

        /**
         * 70/74/59 这些数字不是抄的，是从二项分布解出来的：
         * 高风险 TDR=4%、风险 5%、零偏差 → n 需满足 0.96^n ≤ 0.05 → n=74。
         * 断言精确值而不是"大于多少"，是为了锁住口径 ——
         * 有人把 4% 改成 5%，样本量会立刻从 74 掉到 59，测试变红。
         */
        @Test
        @DisplayName("高风险：TDR 4% / 风险 5% -> 74 项")
        void highRisk() {
            var a = RiskBasedSamplingAdvisor.advise(3, 5000, 0);
            assertThat(a.tolerableRate()).isEqualTo(0.04);
            assertThat(a.risk()).isEqualTo(0.05);
            assertThat(a.sampleSize()).isEqualTo(74);
            assertThat(a.confidenceDesc()).isEqualTo("95%");
            assertThat(a.basis()).contains("高");
        }

        @Test
        @DisplayName("中风险：TDR 5% / 风险 5% -> 59 项（准则附录抽样表口径）")
        void mediumRisk() {
            var a = RiskBasedSamplingAdvisor.advise(2, 5000, 0);
            assertThat(a.tolerableRate()).isEqualTo(0.05);
            assertThat(a.risk()).isEqualTo(0.05);
            assertThat(a.sampleSize()).isEqualTo(59);
        }

        @Test
        @DisplayName("低风险：TDR 7% / 风险 10% -> 32 项")
        void lowRisk() {
            var a = RiskBasedSamplingAdvisor.advise(1, 5000, 0);
            assertThat(a.tolerableRate()).isEqualTo(0.07);
            assertThat(a.risk()).isEqualTo(0.10);
            assertThat(a.sampleSize()).isEqualTo(32);
            assertThat(a.confidenceDesc()).isEqualTo("90%");
        }

        /**
         * 单调性比具体数值更重要：这是"风险导向"四个字的数学表达。
         * 如果哪天有人调参数调出了"高风险比低风险抽得少"，这条测试会立刻拦下来。
         */
        @Test
        @DisplayName("风险越高，样本量越大（单调性）")
        void moreRiskMoreSamples() {
            int high = RiskBasedSamplingAdvisor.advise(3, 5000, 0).sampleSize();
            int medium = RiskBasedSamplingAdvisor.advise(2, 5000, 0).sampleSize();
            int low = RiskBasedSamplingAdvisor.advise(1, 5000, 0).sampleSize();

            assertThat(high).isGreaterThan(medium);
            assertThat(medium).isGreaterThan(low);
        }

        @Test
        @DisplayName("建议样本量与采样引擎直接计算的结果一致")
        void sameSourceAsCalculator() {
            var a = RiskBasedSamplingAdvisor.advise(3, 5000, 0.01);
            var plan = SamplingCalculator.plan(5000, a.tolerableRate(), a.expectedRate(), a.risk());
            assertThat(a.sampleSize()).isEqualTo(plan.sampleSize());
        }
    }

    @Nested
    @DisplayName("边界与异常")
    class Boundaries {

        @Test
        @DisplayName("总体规模小于所需样本量 -> 建议全查")
        void smallPopulationBecomesCensus() {
            var a = RiskBasedSamplingAdvisor.advise(3, 40, 0);
            assertThat(a.sampleSize()).isEqualTo(40);
            assertThat(a.basis()).contains("全查");
        }

        @Test
        @DisplayName("预期偏差率已达到可容忍水平 -> 拒绝建议（业务异常，非 500）")
        void expectedRateTooHigh() {
            assertThatThrownBy(() -> RiskBasedSamplingAdvisor.advise(2, 5000, 0.05))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不可信赖");
        }

        @Test
        @DisplayName("风险等级越界 -> 400")
        void illegalRiskLevel() {
            assertThatThrownBy(() -> RiskBasedSamplingAdvisor.advise(0, 5000, 0))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("风险等级");
            assertThatThrownBy(() -> RiskBasedSamplingAdvisor.advise(4, 5000, 0))
                    .isInstanceOf(BusinessException.class);
        }

        @Test
        @DisplayName("总体规模非正 -> 抽样参数不合法")
        void illegalPopulation() {
            assertThatThrownBy(() -> RiskBasedSamplingAdvisor.advise(2, 0, 0))
                    .isInstanceOf(BusinessException.class);
        }
    }
}
