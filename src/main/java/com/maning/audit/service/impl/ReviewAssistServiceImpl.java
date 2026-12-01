package com.maning.audit.service.impl;

import com.maning.audit.ai.ReviewAction;
import com.maning.audit.ai.ReviewAssistant;
import com.maning.audit.ai.ReviewComment;
import com.maning.audit.ai.ReviewContext;
import com.maning.audit.ai.ReviewSuggestion;
import com.maning.audit.common.constant.Enums;
import com.maning.audit.common.context.UserContext;
import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.ResultCode;
import com.maning.audit.common.util.EvidenceReviewWorkflow;
import com.maning.audit.config.AuditProperties;
import com.maning.audit.entity.AuditEvidence;
import com.maning.audit.entity.AuditIssue;
import com.maning.audit.entity.AuditProject;
import com.maning.audit.mapper.AuditEvidenceMapper;
import com.maning.audit.mapper.AuditIssueMapper;
import com.maning.audit.mapper.AuditProjectMapper;
import com.maning.audit.mapper.EvidenceFlowMapper;
import com.maning.audit.service.ReviewAssistService;
import com.maning.audit.vo.FlowVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * AI 复核助手服务实现
 *
 * <h2>这一层做的三件事</h2>
 *
 * <ol>
 *   <li><b>取事实</b>：证据、事项、项目、流转记录，四张表拼成 {@link ReviewContext}。
 *       注意只取"复核需要的字段"，不 select *，也不把整个项目对象塞进去</li>
 *   <li><b>控权限</b>：谁能看提示 = 谁能复核这一级。否则审计员可以反复点
 *       "AI 提示"来试探复核人关注什么，等于把复核标准提前泄露给被复核方</li>
 *   <li><b>做缓存</b>：key 里带 状态 + 驳回次数 + 可靠性等级 ——
 *       这三个是影响提示内容的变量，任何一项变化都必须重新生成</li>
 * </ol>
 *
 * <h2>为什么缓存 key 要带版本因子</h2>
 *
 * <p>如果只用 evidenceId 做 key，会出现"证据被驳回重做后，提示还是上一轮的"。
 * 这在审计里比没有提示更糟 —— 复核人会按过期的关注点做判断。
 * 带上状态码/驳回次数/可靠性，等价于给提示打了个"内容版本号"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewAssistServiceImpl implements ReviewAssistService {

    /** 最近复核意见最多带几条进上下文，太多会稀释模型注意力 */
    private static final int MAX_RECENT_COMMENTS = 3;

    private final AuditEvidenceMapper evidenceMapper;
    private final AuditIssueMapper issueMapper;
    private final AuditProjectMapper projectMapper;
    private final EvidenceFlowMapper flowMapper;
    private final ReviewAssistant reviewAssistant;
    private final RedisTemplate<String, Object> redisTemplate;
    private final AuditProperties props;

    @Override
    public ReviewSuggestion suggest(Long evidenceId) {
        Prepared p = prepare(evidenceId);
        AuditEvidence evidence = p.evidence();

        String cacheKey = props.getCache().getAiReviewKey() + evidenceId
                + ":" + evidence.getStatus()
                + ":" + p.rejectCount()
                + ":" + evidence.getReliability();

        ReviewSuggestion cached = readCache(cacheKey);
        if (cached != null) {
            // 缓存里存的是原始结果，这里补打"命中缓存"标记，不写回（否则永远是 true）
            cached.setCached(true);
            return cached;
        }

        ReviewSuggestion suggestion = reviewAssistant.suggest(p.context());
        log.info("生成复核提示: evidenceNo={}, source={}, degraded={}, hints={}, 耗时={}ms",
                evidence.getEvidenceNo(), suggestion.getSource(), suggestion.isDegraded(),
                suggestion.getHints().size(), suggestion.getElapsedMs());

        writeCache(cacheKey, suggestion);
        return suggestion;
    }

    /**
     * 起草复核意见。
     *
     * <p><b>不读也不写缓存</b>：提示可以缓存（同一状态下的关注点是稳定的），
     * 但意见不行 —— 复核人往往要点两三次、每次改两个字再看结果。
     * 缓存会让"改了表述重新生成"永远拿到同一段话，体验上比没有这个功能更糟。
     */
    @Override
    public ReviewComment draftComment(Long evidenceId, ReviewAction action) {
        Prepared p = prepare(evidenceId);
        ReviewComment comment = reviewAssistant.draftComment(p.context(), action);
        log.info("起草复核意见: evidenceNo={}, action={}, source={}, degraded={}, 耗时={}ms",
                p.evidence().getEvidenceNo(), action, comment.getSource(), comment.isDegraded(),
                comment.getElapsedMs());
        return comment;
    }

    /* ==================================================================
     * 前置校验与取数
     * ================================================================== */

    /**
     * 取数 + 校验，两个入口共用。
     *
     * <p>抽出来是因为 <b>suggest 和 draftComment 的准入条件必须完全一致</b>：
     * 能看提示就能起草意见，不能看提示就不能起草。两份重复的校验代码迟早会分叉，
     * 那时就会出现"某个角色能生成意见但看不到提示"这种没人解释得清的差异。
     */
    private Prepared prepare(Long evidenceId) {
        AuditEvidence evidence = evidenceMapper.selectById(evidenceId);
        if (evidence == null) {
            throw new BusinessException(ResultCode.DATA_NOT_FOUND, "证据不存在或已删除");
        }

        // 只有处于复核流程中的证据才需要复核辅助。
        // 草稿/已确认/已驳回 给提示没有意义，还会让用户误以为"系统在催他复核"
        int level = EvidenceReviewWorkflow.currentReviewLevel(evidence.getStatus());
        if (level == 0) {
            throw new BusinessException(ResultCode.EVIDENCE_STATUS_ILLEGAL,
                    "当前状态【" + Enums.EvidenceStatus.descOf(evidence.getStatus())
                            + "】不在复核流程中，无需生成复核辅助内容");
        }

        // 权限：与真正执行复核用的是同一套判定，避免"能看提示但不能复核"的口径分裂
        EvidenceReviewWorkflow.checkReviewPermission(
                UserContext.getRoleEnum(), UserContext.getRoleDesc(), level);

        List<FlowVO> flows = flowMapper.selectByEvidenceId(evidenceId);
        int rejectCount = (int) flows.stream()
                .filter(f -> f.getAction() != null && f.getAction().startsWith("REJECT"))
                .count();

        return new Prepared(evidence, rejectCount, buildContext(evidence, flows, rejectCount));
    }

    /** 取数结果打包，避免每个入口都重复三个局部变量 */
    private record Prepared(AuditEvidence evidence, int rejectCount, ReviewContext context) {
    }


    /* ==================================================================
     * 上下文组装
     * ================================================================== */

    private ReviewContext buildContext(AuditEvidence e, List<FlowVO> flows, int rejectCount) {
        AuditIssue issue = e.getIssueId() == null ? null : issueMapper.selectById(e.getIssueId());
        AuditProject project = e.getProjectId() == null ? null : projectMapper.selectById(e.getProjectId());

        Enums.Reliability level = findByCode(e.getReliability());

        return ReviewContext.builder()
                .evidenceId(e.getId())
                .evidenceNo(e.getEvidenceNo())
                .evidenceName(e.getEvidenceName())
                .evidenceTypeName(Enums.EvidenceType.descOf(e.getEvidenceType()))
                .source(e.getSource())
                .sourceTypeName(Enums.EvidenceSource.descOf(e.getSourceType()))
                .acquireMethodName(Enums.AcquireMethod.descOf(e.getAcquireMethod()))
                .formTypeName(Enums.EvidenceForm.descOf(e.getFormType()))
                .originalityName(Enums.Originality.descOf(e.getOriginality()))
                .controlEffective(e.getControlEffective())
                .reliabilityCode(e.getReliability())
                .reliabilityGrade(level.getGrade())
                .reliabilityBasis(e.getReliabilityBasis())
                .issueTitle(issue == null ? null : issue.getIssueTitle())
                .riskPoint(issue == null ? null : issue.getRiskPoint())
                .projectRiskLevel(project == null ? null : project.getRiskLevel())
                .status(e.getStatus())
                .currentLevel(EvidenceReviewWorkflow.currentReviewLevel(e.getStatus()))
                .currentLevelName(Enums.ReviewLevel.descOf(
                        EvidenceReviewWorkflow.currentReviewLevel(e.getStatus())))
                .rejectCount(rejectCount)
                .recentComments(recentComments(flows))
                .hasAttachment(StringUtils.hasText(e.getFilePath()))
                .remark(e.getRemark())
                .build();
    }

    /**
     * 取最近几条复核意见。
     *
     * <p>流转记录按时间正序返回，这里倒序取：复核人最关心"上一轮说了什么"，
     * 而不是"三个月前创建时写了什么"。
     */
    private List<String> recentComments(List<FlowVO> flows) {
        List<String> out = new ArrayList<>();
        for (int i = flows.size() - 1; i >= 0 && out.size() < MAX_RECENT_COMMENTS; i--) {
            FlowVO f = flows.get(i);
            if (f.getReviewLevel() != null && StringUtils.hasText(f.getComment())) {
                out.add("[" + Enums.ReviewLevel.descOf(f.getReviewLevel()) + "] " + f.getComment());
            }
        }
        return out;
    }

    private Enums.Reliability findByCode(Integer code) {
        if (code != null) {
            for (Enums.Reliability r : Enums.Reliability.values()) {
                if (Objects.equals(r.getCode(), code)) {
                    return r;
                }
            }
        }
        return Enums.Reliability.LOW;
    }

    /* ==================================================================
     * 缓存
     * ================================================================== */

    /**
     * 读缓存。任何异常都当作未命中 ——
     * Redis 不可用时应该降级为"直接生成"，而不是让整个复核页打不开。
     */
    private ReviewSuggestion readCache(String key) {
        try {
            Object v = redisTemplate.opsForValue().get(key);
            if (v instanceof ReviewSuggestion s) {
                return s;
            }
        } catch (Exception ex) {
            log.warn("读取复核提示缓存失败，按未命中处理: {}", key, ex);
        }
        return null;
    }

    private void writeCache(String key, ReviewSuggestion suggestion) {
        try {
            long ttl = props.getCache().getAiReviewTtl() == null ? 600L : props.getCache().getAiReviewTtl();
            redisTemplate.opsForValue().set(key, suggestion, ttl, TimeUnit.SECONDS);
        } catch (Exception ex) {
            // 缓存写失败不影响结果正确性，只影响成本
            log.warn("写入复核提示缓存失败: {}", key, ex);
        }
    }
}
