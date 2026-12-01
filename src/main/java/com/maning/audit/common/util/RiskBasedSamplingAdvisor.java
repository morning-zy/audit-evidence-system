package com.maning.audit.common.util;

import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.ResultCode;

/**
 * 风险导向抽样参数建议器 —— 把"项目风险等级"接到抽样参数上
 *
 * <h2>为什么需要这个东西</h2>
 *
 * <p>准则 1211 号《通过了解被审计单位及其环境识别和评估重大错报风险》要求
 * 审计工作围绕风险评估展开：<b>风险越高的领域，需要越充分的审计证据</b>。
 * 而"证据是否充分"在控制测试里最终落到两个旋钮上：
 * <ul>
 *   <li>可容忍偏差率（TDR）—— 我能容忍这个控制错到什么程度</li>
 *   <li>信赖过度风险 —— 我有多怕"控制其实坏了但我判它好"</li>
 * </ul>
 *
 * <p>这两个旋钮拧紧，样本量就上去；拧松，样本量就下来。
 * 所以"高风险项目要多抽"不是一句口号，是可以算出具体张数的：
 * <pre>
 *   风险等级   可容忍偏差率   信赖过度风险   样本量(EDR=0)
 *   高          4%             5%             74
 *   中          5%             5%             59
 *   低          7%            10%             32
 * </pre>
 *
 * <h2>为什么单独抽一个类而不是写在 Service 里</h2>
 *
 * <p>和 {@link EvidenceReviewWorkflow} 同一个理由：这是纯规则，不碰数据库，
 * 可以单测穷举"三档风险 × 若干总体规模"，也能保证"建议"和"计算"用的是
 * 同一套 {@link SamplingCalculator} —— 建议的样本量不是另写一份公式拍出来的，
 * 而是拿建议参数当场解出来的，两者永远一致。
 *
 * <h2>它不是"自动帮你填参数"</h2>
 *
 * <p>本类只给<b>建议值 + 依据</b>，最终填什么由审计人员决定并签字负责。
 * 审计准则要求职业判断不能被系统替代，系统的角色是"把制度口径摆到台面上"，
 * 让人改参数时知道自己偏离了哪一档。
 */
public final class RiskBasedSamplingAdvisor {

    /** 项目风险等级：1 低 / 2 中 / 3 高（与 audit_project.risk_level 一致） */
    private static final int RISK_HIGH = 3;
    private static final int RISK_MEDIUM = 2;

    private RiskBasedSamplingAdvisor() {
    }

    /**
     * 抽样参数建议
     *
     * @param riskLevel      项目风险等级 1/2/3
     * @param tolerableRate  建议的可容忍偏差率
     * @param risk           建议的信赖过度风险
     * @param expectedRate   沿用的预期偏差率（由调用方按历史数据给出，默认 0）
     * @param sampleSize     按上述参数当场解出的样本量
     * @param confidenceDesc 置信水平描述，如"95%"
     * @param basis          建议依据，可直接写进底稿
     */
    public record Advice(int riskLevel,
                         double tolerableRate,
                         double risk,
                         double expectedRate,
                         int sampleSize,
                         String confidenceDesc,
                         String basis) {
    }

    /**
     * 给出建议
     *
     * @param riskLevel      项目风险等级 1低/2中/3高
     * @param populationSize 总体规模（本期该控制涉及的凭证/交易笔数）
     * @param expectedRate   预期偏差率，无历史数据传 0
     */
    public static Advice advise(int riskLevel, int populationSize, double expectedRate) {
        if (riskLevel < 1 || riskLevel > 3) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "项目风险等级只能是 1(低)/2(中)/3(高)");
        }
        if (populationSize <= 0) {
            throw new BusinessException(ResultCode.SAMPLING_PARAM_ILLEGAL, "总体规模必须大于 0");
        }
        if (expectedRate < 0 || expectedRate >= 1) {
            throw new BusinessException(ResultCode.SAMPLING_PARAM_ILLEGAL, "预期偏差率应在 [0,1) 区间");
        }

        double tolerable;
        double risk;
        String riskDesc;
        String reason;
        if (riskLevel == RISK_HIGH) {
            // 高风险：收紧可容忍偏差率到 4%，风险保持 5%。
            // 收紧 TDR 比降低风险水平更有效 —— 它直接把"可接受的错误程度"压下来，
            // 而不是只提高"发现错误的把握"。
            tolerable = 0.04;
            risk = 0.05;
            riskDesc = "高";
            reason = "项目固有风险高，控制测试一旦失效将直接影响审计结论，因此把可容忍偏差率收紧至 4%";
        } else if (riskLevel == RISK_MEDIUM) {
            tolerable = 0.05;
            risk = 0.05;
            riskDesc = "中";
            reason = "项目风险中等，采用准则附录抽样表的常用口径 5% / 5%";
        } else {
            // 低风险：放宽到 7%、风险放到 10%。
            // 但不能无限放宽 —— 可容忍偏差率超过 10% 时，控制即使有明显缺陷
            // 也很难被样本发现，此时抽样本身就失去意义，那种情况应改做实质性程序。
            tolerable = 0.07;
            risk = 0.10;
            riskDesc = "低";
            reason = "项目风险低，可容忍偏差率放宽至 7%、信赖过度风险放宽至 10%，在保证结论有效的前提下控制样本量";
        }

        if (expectedRate >= tolerable) {
            throw new BusinessException(ResultCode.SAMPLING_PARAM_ILLEGAL,
                    String.format("预期偏差率 %.2f%% 已达到/超过可容忍偏差率 %.2f%%，该控制不可信赖，应改为实质性程序",
                            expectedRate * 100, tolerable * 100));
        }

        // 建议值与算出的样本量必须同源：直接调用采样引擎，避免"两份公式漂移"
        SamplingCalculator.SamplingPlan plan;
        try {
            plan = SamplingCalculator.plan(populationSize, tolerable, expectedRate, risk);
        } catch (IllegalArgumentException e) {
            // 采样引擎在"预期偏差率过于接近可容忍偏差率"时抛 IllegalArgumentException。
            // 这是业务判断（该控制不可信赖），不是程序错误，必须转成业务异常给前端友好提示
            throw new BusinessException(ResultCode.SAMPLING_PARAM_ILLEGAL, e.getMessage());
        }

        String confidence = risk <= 0.05 ? "95%" : "90%";
        String basis = String.format(
                "项目风险等级【%s】：%s；按准则 1314 号，置信水平 %s、预期偏差率 %.2f%%，"
                        + "解出样本量 %d 项%s。实际抽样时可调整参数，但低于本建议值需在底稿中说明理由。",
                riskDesc, reason, confidence, expectedRate * 100, plan.sampleSize(),
                plan.census() ? "（总体规模小于所需样本量，退化为全查）" : "");

        return new Advice(riskLevel, tolerable, risk, expectedRate, plan.sampleSize(), confidence, basis);
    }
}
