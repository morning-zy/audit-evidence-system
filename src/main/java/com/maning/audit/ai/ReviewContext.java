package com.maning.audit.ai;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 复核助手输入上下文 —— 一条证据的"事实快照"
 *
 * <h2>为什么是个扁平的事实对象，而不是直接把实体扔给 AI</h2>
 *
 * <p>大模型最容易犯的错不是"不会写"，是<b>编</b>。如果给它整张表，
 * 它会开始脑补表里没有的东西（比如"该证据已取得函证回函"——其实没有）。
 * 所以这里只放两样东西：
 * <ol>
 *   <li><b>业务事实</b>：五维度取值、可靠性等级、风险等级、驳回次数 —— 全部来自数据库</li>
 *   <li><b>制度口径</b>：当前是第几级复核、本级关注范围 —— 来自状态机</li>
 * </ol>
 * 提示词里再明确"只能依据给定事实，不得推断未提供的信息"。
 *
 * <h2>为什么用 @Data 而不是 record</h2>
 *
 * <p>字段有十几个，全部由组装方按需填写；record 需要一次性给全参数，
 * 调用处会变成一坨看不出含义的位置参数。这里用 Builder 让"填了哪些、
 * 没填哪些"一眼可见。
 */
@Data
@Builder(toBuilder = true)
public class ReviewContext {

    /* ---------------- 证据本体 ---------------- */

    private Long evidenceId;
    private String evidenceNo;
    private String evidenceName;
    /** 证据类型中文，如"书证""访谈记录" */
    private String evidenceTypeName;
    /** 证据来源的自由文本，编制人写的 */
    private String source;

    /* ---------------- 可靠性五维度（准则 1301 号 第三条） ---------------- */

    private String sourceTypeName;
    private String acquireMethodName;
    private String formTypeName;
    private String originalityName;
    /** 仅内部来源有意义：true 控制有效 / false 控制薄弱 / null 未评价 */
    private Boolean controlEffective;

    /** 可靠性等级码 1低(D) 2中(C) 3高(B) 4很高(A) */
    private Integer reliabilityCode;
    private String reliabilityGrade;
    /** 系统算出的评级依据原文 */
    private String reliabilityBasis;

    /* ---------------- 业务背景 ---------------- */

    /** 所属审计事项标题 */
    private String issueTitle;
    /** 事项的风险点描述（审计员立项时写的） */
    private String riskPoint;
    /** 项目风险等级 1低/2中/3高 */
    private Integer projectRiskLevel;

    /* ---------------- 流程状态 ---------------- */

    /** 证据状态码 */
    private Integer status;
    /** 当前待复核级别 1/2/3，0 表示不在复核中 */
    private Integer currentLevel;
    private String currentLevelName;

    /** 该证据历史上被驳回的次数 */
    private int rejectCount;
    /** 最近几次复核意见原文（含通过与驳回），最新的在前 */
    private List<String> recentComments;

    /** 是否已上传附件 */
    private boolean hasAttachment;
    /** 编制人备注（低可靠性证据要求写补充佐证方案） */
    private String remark;
}
