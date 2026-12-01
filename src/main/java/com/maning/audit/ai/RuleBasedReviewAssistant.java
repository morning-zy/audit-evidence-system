package com.maning.audit.ai;

import com.maning.audit.common.constant.Enums;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于审计准则的规则引擎 —— AI 复核助手的"降级底座"
 *
 * <h2>为什么要有规则实现，不能直接上大模型</h2>
 *
 * <p>三个理由，按重要性排：
 * <ol>
 *   <li><b>可复现</b>：审计底稿要求同样的输入永远得到同样的结论。
 *       大模型有温度参数、有版本漂移，同一份证据今天和明天给的提示可能不同 ——
 *       这在底稿复核时是致命的（"上次系统说没问题"没法作为依据）</li>
 *   <li><b>可离线</b>：不能要求演示环境有外网、有 API key。
 *       规则引擎零依赖，克隆下来就能跑</li>
 *   <li><b>可解释</b>：每条规则对应一条准则条款，出处是确定的；
 *       模型给的"依据"有可能是编的（幻觉），必须人工核对</li>
 * </ol>
 *
 * <h2>规则怎么来的</h2>
 *
 * <p>不是拍脑袋列的"常见问题清单"，而是把审计准则里"复核人应当关注什么"
 * 翻译成对结构化字段的判定：
 * <pre>
 *   准则 1301 号 第三条    → 五维度取值直接映射提示（来源/原件性/控制有效性）
 *   准则 1301 号 应用指南  → 管理层声明不能替代其他证据
 *   准则 1211 号           → 高风险项目下低可靠性证据需追加程序
 *   准则 1313 号           → 分析性复核要能说明预期值的来源与可靠性
 *   三级复核制度           → 本级复核的关注范围不同（详细/一般/重点）
 *   质量管理准则 5101 号   → 反复驳回的证据需关注底稿质量
 * </pre>
 *
 * <p>规则判断全部基于 {@link ReviewContext} 的字段，不查库、不调外部服务，
 * 所以能用普通 JUnit 把每种组合都测一遍（见 {@code RuleBasedReviewAssistantTest}）。
 */
public class RuleBasedReviewAssistant implements ReviewAssistant {

    /**
     * 最多返回几条。
     *
     * <p>原来是 6 条，实测发现"上一轮复核意见"因为排在 INFO 组末尾被截掉 ——
     * 而那条恰恰是复核人最需要的上下文。放宽到 8：面板仍然一屏能看完，
     * 又不至于把有用信息挤出去。
     */
    private static final int MAX_HINTS = 8;

    @Override
    public String source() {
        return "RULE";
    }

    @Override
    public ReviewSuggestion suggest(ReviewContext ctx) {
        long start = System.currentTimeMillis();
        List<ReviewHint> hints = evaluate(ctx);
        return ReviewSuggestion.ofRule(hints, System.currentTimeMillis() - start);
    }

    @Override
    public ReviewComment draftComment(ReviewContext ctx, ReviewAction action) {
        long start = System.currentTimeMillis();
        return ReviewComment.ofRule(draft(ctx, action), System.currentTimeMillis() - start);
    }

    /* ==================================================================
     * 复核意见起草（模板）
     * ================================================================== */

    /**
     * 用模板拼一段复核意见 —— 大模型不可用时的兜底。
     *
     * <p><b>它不是"填空式公文"</b>：每一处可变内容都来自结构化事实
     * （可靠性等级、事项风险点、规则引擎判出的问题），所以同一份证据永远得到同一段话。
     * 这正是审计底稿需要的性质 —— 可复现，可核对。
     *
     * <p><b>不同级别写不同的话</b>：一级说"逐张核对、附件齐全"，
     * 二级说"金额与账项一致"，三级说"未见未解决的重大分歧"。
     * 三级复核制度的价值就在"每级关注点不同"，意见要是全写成一样，
     * 就等于自己承认这三个人做的是同一件事。
     *
     * <p><b>低可靠性证据通过时不能写得那么干脆</b>：C/D 级证据如果本级同意通过，
     * 意见必须体现"已考虑其局限、有其他佐证"，否则底稿上会出现
     * "证据可靠性 D 级…同意通过"这种自相矛盾的记录。
     */
    static String draft(ReviewContext ctx, ReviewAction action) {
        if (ctx == null || action == null) {
            return "";
        }
        String subject = subject(ctx);
        return action == ReviewAction.APPROVE
                ? draftApprove(ctx, subject)
                : draftReject(ctx, subject);
    }

    private static String draftApprove(ReviewContext ctx, String subject) {
        int level = ctx.getCurrentLevel() == null ? 1 : ctx.getCurrentLevel();
        String rel = reliabilityPhrase(ctx.getReliabilityGrade());
        String risk = riskPhrase(ctx.getRiskPoint());

        return switch (level) {
            case 2 -> "经一般复核，" + subject + rel + "；" + risk
                    + "金额与相关账项核对一致，未发现调整事项。同意通过本级复核，转主任会计师复核。";
            case 3 -> "经重点复核，" + subject + rel + "；" + risk
                    + "未见未解决的重大分歧，证据足以支撑拟出具的结论。同意通过，该证据生效。";
            default -> "经详细复核，" + subject + rel + "；" + risk
                    + "证据与所属事项对应关系清晰，附件齐全，内容核对无误。同意通过本级复核，转部门经理复核。";
        };
    }

    private static String draftReject(ReviewContext ctx, String subject) {
        List<String> problems = new ArrayList<>();
        for (ReviewHint h : evaluate(ctx)) {
            if ("HIGH".equals(h.getLevel())) {
                problems.add(h.getTitle());
            }
            if (problems.size() >= 2) {
                break;
            }
        }

        if (problems.isEmpty()) {
            // 规则没判出硬伤，但人还是要驳回 —— 不能替人编造问题，
            // 只能如实写成"未达本级要求"，把具体理由留给人补
            return "经复核，" + subject + "未达到本级复核要求，需补充相关资料并说明情况后重新提交。";
        }
        return "经复核，" + subject + "存在以下问题：" + String.join("；", problems)
                + "。建议补充相应资料并按准则要求完善底稿后重新提交复核。";
    }

    /** 《证据名》（编号），名称过长截断，避免意见正文里一长串 */
    private static String subject(ReviewContext ctx) {
        String name = ctx.getEvidenceName() == null || ctx.getEvidenceName().isBlank()
                ? "该证据" : abbreviate(ctx.getEvidenceName(), 24);
        String no = ctx.getEvidenceNo();
        return no == null || no.isBlank() ? name : name + "（" + no + "）";
    }

    /** 可靠性等级 → 一句能写进意见的定语 */
    private static String reliabilityPhrase(String grade) {
        if (grade == null) {
            return "，可靠性未经评定";
        }
        return switch (grade) {
            case "A" -> "，来源独立、形式完整，证明力充分";
            case "B" -> "，具备必要的证明力";
            case "C" -> "，证明力有限，已结合其他佐证一并考虑";
            case "D" -> "，单独不具备证明力，须有其他证据相互印证";
            default -> "";
        };
    }

    /** 事项风险点 → 一句"已针对什么作了重点核对" */
    private static String riskPhrase(String riskPoint) {
        if (riskPoint == null || riskPoint.isBlank()) {
            return "";
        }
        return "已针对事项风险点（" + abbreviate(riskPoint, 30) + "）作重点核对，";
    }


    /**
     * 纯规则求值 —— 抽成 static 是为了单测能直接调，不用起 Spring 容器。
     *
     * <p>顺序即优先级：先放"程序性硬伤"（无附件、可靠性过低），
     * 再放"准则依据类"（原件、来源、控制），最后放"流程历史类"（驳回次数）。
     * 复核人从上往下看，先看到的应该是最该处理的。
     */
    static List<ReviewHint> evaluate(ReviewContext ctx) {
        List<ReviewHint> hints = new ArrayList<>();
        if (ctx == null) {
            return hints;
        }

        // ---- 1. 本级关注范围：让复核人知道自己这一级该看什么 ----
        if (ctx.getCurrentLevel() != null && ctx.getCurrentLevel() > 0) {
            hints.add(ReviewHint.info(
                    "当前为第 " + ctx.getCurrentLevel() + " 级【" + nullSafe(ctx.getCurrentLevelName()) + "】",
                    switch (ctx.getCurrentLevel()) {
                        case 1 -> "详细复核要求逐张核对全部底稿：证据与事项的对应关系、附件完整性、金额与日期的一致性，本级不看全量就走不到下一级。";
                        case 2 -> "一般复核聚焦重要会计账项与调整事项：重点看金额重大的证据、涉及会计估计与判断的部分，不必重复一级的全量核对。";
                        case 3 -> "重点复核聚焦重大审计问题与审计意见：关注是否存在未解决的重大分歧、证据是否足以支撑拟出具的结论。";
                        default -> "当前不在复核流程中。";
                    },
                    "会计师事务所质量管理准则第 5101 号（三级复核制度）"));
        }

        // ---- 2. 程序性硬伤：没有附件就没有证据 ----
        if (!ctx.isHasAttachment()) {
            hints.add(ReviewHint.high(
                    "未上传证据附件",
                    "底稿只有文字描述、没有可核查的原始材料，无法证明审计程序已经执行。此类证据不应通过复核。",
                    "准则 1301 号 第三条（审计证据应当可核查）"));
        }

        // ---- 3. 可靠性等级：C 级及以下证明力不足 ----
        Integer rel = ctx.getReliabilityCode();
        if (rel != null && rel <= Enums.Reliability.MEDIUM.getCode()) {
            boolean low = rel <= Enums.Reliability.LOW.getCode();
            hints.add(low
                    ? ReviewHint.high("可靠性 D 级，单独不具备证明力",
                    "该证据在来源、形式、原件性上多重缺陷叠加，只能作为线索。若据以形成结论，须取得替代性证据或追加审计程序。",
                    "准则 1301 号 第三条")
                    : ReviewHint.medium("可靠性 C 级，证明力有限",
                    "单一 C 级证据不足以支持审计结论。请确认底稿中已附补充佐证方案（如函证原件、第三方报告），否则应要求编制人补充。",
                    "准则 1301 号 第三条"));
        }

        // ---- 4. 原件性：复印件/扫描件的篡改风险 ----
        if ("复印件".equals(ctx.getOriginalityName())) {
            hints.add(ReviewHint.medium(
                    "证据为复印件，未核对原件",
                    "复印件存在篡改与替换风险，准则要求原件优于复印件。若确实无法取得原件，应在底稿中记录原因及替代程序（如现场查阅原件并拍照留档）。",
                    "准则 1301 号 第三条（五）"));
        } else if ("扫描件".equals(ctx.getOriginalityName())) {
            hints.add(ReviewHint.info(
                    "证据为扫描件",
                    "扫描件可作为证据使用，但应确认扫描过程未失真，必要时与原件抽样核对。",
                    "准则 1301 号 第三条（五）"));
        }

        // ---- 5. 管理层声明：不能替代其他证据 ----
        if ("管理层声明/口头答复".equals(ctx.getSourceTypeName())) {
            hints.add(ReviewHint.medium(
                    "证据为管理层声明",
                    "准则应用指南明确：管理层声明不能替代审计人员本应获取的其他审计证据，只能作为补充。若该事项仅有声明，需追加实质性程序。",
                    "准则 1301 号 应用指南"));
        }

        // ---- 6. 内部控制薄弱时的内部证据 ----
        if ("被审计单位内部生成".equals(ctx.getSourceTypeName())
                && Boolean.FALSE.equals(ctx.getControlEffective())) {
            hints.add(ReviewHint.medium(
                    "内部证据且控制被评价为薄弱",
                    "控制薄弱意味着内部生成的数据本身可能不可靠。需追加控制测试或扩大实质性程序范围，不能仅依赖该证据。",
                    "准则 1301 号 第三条（二）"));
        }

        // ---- 7. 分析性复核：预期值来源必须可验证 ----
        if ("分析性复核".equals(ctx.getEvidenceTypeName())) {
            hints.add(ReviewHint.medium(
                    "分析性复核证据需说明预期值来源",
                    "分析性程序的证明力取决于预期值是否可靠、可容忍差异是否合理。底稿中应写明预期值的计算口径与数据来源。",
                    "准则 1313 号（分析程序）"));
        }

        // ---- 8. 高风险项目下的弱证据 ----
        if (ctx.getProjectRiskLevel() != null && ctx.getProjectRiskLevel() >= 3
                && rel != null && rel < Enums.Reliability.HIGH.getCode()) {
            hints.add(ReviewHint.high(
                    "高风险项目，证据可靠性偏低",
                    "项目被评估为高风险，而本条证据未达到 B 级。风险导向要求高风险领域获取更充分、更适当的证据，建议要求补充外部证据或扩大测试范围。",
                    "准则 1211 号（风险评估）"));
        }

        // ---- 9. 历史驳回：反复退稿是底稿质量的信号 ----
        if (ctx.getRejectCount() >= 2) {
            hints.add(ReviewHint.high(
                    "该证据已被驳回 " + ctx.getRejectCount() + " 次",
                    "反复驳回通常说明编制人对该事项的取证方向理解有偏差。建议本级复核时先看前几轮意见是否真正落实，必要时与编制人当面沟通取证要求。",
                    "质量管理准则第 5101 号（项目质量复核）"));
        } else if (ctx.getRejectCount() == 1) {
            hints.add(ReviewHint.info(
                    "该证据曾被打回一次",
                    "请核对上一轮驳回意见中提出的问题是否已在本次修改中解决，避免同一问题二次退回。",
                    "质量管理准则第 5101 号（项目质量复核）"));
        }

        // ---- 10. 上一轮意见原文：直接摆到复核人眼前 ----
        List<String> comments = ctx.getRecentComments();
        if (comments != null && !comments.isEmpty()) {
            String last = comments.get(0);
            if (last != null && !last.isBlank()) {
                hints.add(ReviewHint.info(
                        "上一轮复核意见",
                        "「" + abbreviate(last, 120) + "」—— 请对照本条意见核对修改情况。",
                        "evidence_flow 流转留痕"));
            }
        }

        // ---- 11. 什么都没命中：也要给一句，避免"空白面板"被当成故障 ----
        boolean hasActionable = hints.stream().anyMatch(h -> !"INFO".equals(h.getLevel()));
        if (!hasActionable) {
            hints.add(ReviewHint.info(
                    "未发现明显的准则符合性问题",
                    "五维度取值、附件与流程状态未见异常。仍请核对证据与事项的对应关系及金额一致性。",
                    "审计实务"));
        }

        return trim(hints);
    }

    /** 按 HIGH > MEDIUM > INFO 稳定排序后截断 */
    private static List<ReviewHint> trim(List<ReviewHint> hints) {
        List<ReviewHint> sorted = new ArrayList<>(hints);
        sorted.sort((a, b) -> Integer.compare(weight(b.getLevel()), weight(a.getLevel())));
        return sorted.size() <= MAX_HINTS ? sorted : new ArrayList<>(sorted.subList(0, MAX_HINTS));
    }

    private static int weight(String level) {
        return switch (level == null ? "" : level) {
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            default -> 1;
        };
    }

    private static String nullSafe(String s) {
        return s == null ? "复核" : s;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
