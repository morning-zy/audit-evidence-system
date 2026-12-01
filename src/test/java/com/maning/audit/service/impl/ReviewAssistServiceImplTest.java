package com.maning.audit.service.impl;

import com.maning.audit.ai.ReviewAssistant;
import com.maning.audit.ai.ReviewContext;
import com.maning.audit.ai.ReviewHint;
import com.maning.audit.ai.ReviewSuggestion;
import com.maning.audit.common.constant.Enums;
import com.maning.audit.common.context.UserContext;
import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.ResultCode;
import com.maning.audit.config.AuditProperties;
import com.maning.audit.entity.AuditEvidence;
import com.maning.audit.entity.AuditIssue;
import com.maning.audit.entity.AuditProject;
import com.maning.audit.mapper.AuditEvidenceMapper;
import com.maning.audit.mapper.AuditIssueMapper;
import com.maning.audit.mapper.AuditProjectMapper;
import com.maning.audit.mapper.EvidenceFlowMapper;
import com.maning.audit.vo.FlowVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 复核助手服务 —— 权限、缓存、上下文组装
 *
 * <h2>为什么不测"模型输出得好不好"</h2>
 *
 * <p>模型输出质量无法用单元测试断言（也不该由单测来保证）。
 * 这一层能测、也必须测的是<b>边界</b>：
 * <ul>
 *   <li>不在复核流程中的证据，不该给提示</li>
 *   <li>没有复核权的人，不该能看提示（否则复核口径泄露）</li>
 *   <li>同一状态重复请求，必须走缓存而不是反复烧 token</li>
 *   <li>喂给助手的上下文，驳回次数与上一轮意见必须取对</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AI 复核助手服务")
class ReviewAssistServiceImplTest {

    @Mock
    private AuditEvidenceMapper evidenceMapper;
    @Mock
    private AuditIssueMapper issueMapper;
    @Mock
    private AuditProjectMapper projectMapper;
    @Mock
    private EvidenceFlowMapper flowMapper;
    @Mock
    private ReviewAssistant reviewAssistant;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOps;

    @InjectMocks
    private ReviewAssistServiceImpl service;

    private final AuditProperties props = new AuditProperties();

    @BeforeEach
    void setUp() throws Exception {
        java.lang.reflect.Field f = ReviewAssistServiceImpl.class.getDeclaredField("props");
        f.setAccessible(true);
        f.set(service, props);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void loginAs(long userId, Enums.Role role) {
        UserContext.set(new UserContext.LoginUser(userId, "u" + userId, "测试" + userId, role.getCode()));
    }

    private AuditEvidence evidence(Integer status) {
        AuditEvidence e = new AuditEvidence();
        e.setId(1L);
        e.setEvidenceNo("EV20260001");
        e.setProjectId(10L);
        e.setIssueId(20L);
        e.setEvidenceName("银行询证函回函");
        e.setEvidenceType("DOCUMENT");
        e.setSourceType("EXTERNAL");
        e.setAcquireMethod("DIRECT");
        e.setFormType("WRITTEN");
        e.setOriginality("ORIGINAL");
        e.setControlEffective(true);
        e.setReliability(4);
        e.setReliabilityBasis("外部独立来源 + 原件");
        e.setStatus(status);
        e.setFilePath("/upload/a.pdf");
        e.setSubmitBy(3L);
        return e;
    }

    @Nested
    @DisplayName("准入控制")
    class Guard {

        @Test
        @DisplayName("证据不在复核流程中 -> 3003，不调用模型")
        void notReviewing() {
            loginAs(7L, Enums.Role.LEADER);
            when(evidenceMapper.selectById(1L))
                    .thenReturn(evidence(Enums.EvidenceStatus.CONFIRMED.getCode()));

            assertThatThrownBy(() -> service.suggest(1L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ResultCode.EVIDENCE_STATUS_ILLEGAL.getCode())
                    .hasMessageContaining("不在复核流程");

            verify(reviewAssistant, never()).suggest(any());
        }

        @Test
        @DisplayName("审计员（无复核权）请求提示 -> 3008")
        void auditorDenied() {
            loginAs(9L, Enums.Role.AUDITOR);
            when(evidenceMapper.selectById(1L))
                    .thenReturn(evidence(Enums.EvidenceStatus.PENDING_REVIEW.getCode()));

            assertThatThrownBy(() -> service.suggest(1L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ResultCode.EVIDENCE_REVIEW_LEVEL_DENIED.getCode());

            verify(reviewAssistant, never()).suggest(any());
        }

        @Test
        @DisplayName("证据不存在 -> 2001")
        void notFound() {
            loginAs(7L, Enums.Role.LEADER);
            when(evidenceMapper.selectById(1L)).thenReturn(null);

            assertThatThrownBy(() -> service.suggest(1L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("code", ResultCode.DATA_NOT_FOUND.getCode());
        }
    }

    @Nested
    @DisplayName("缓存")
    class Cache {

        @Test
        @DisplayName("命中缓存 -> 不调用助手，标记 cached")
        void hit() {
            loginAs(7L, Enums.Role.LEADER);
            when(evidenceMapper.selectById(1L))
                    .thenReturn(evidence(Enums.EvidenceStatus.PENDING_REVIEW.getCode()));
            when(flowMapper.selectByEvidenceId(1L)).thenReturn(List.of());

            ReviewSuggestion cached = new ReviewSuggestion();
            cached.setSource("RULE");
            cached.setHints(List.of(ReviewHint.info("缓存提示", "d", "b")));
            when(valueOps.get(anyString())).thenReturn(cached);

            ReviewSuggestion r = service.suggest(1L);

            assertThat(r.isCached()).isTrue();
            verify(reviewAssistant, never()).suggest(any());
        }

        @Test
        @DisplayName("未命中 -> 调用助手并写缓存，key 带状态/驳回次数/可靠性")
        void miss() {
            loginAs(7L, Enums.Role.LEADER);
            when(evidenceMapper.selectById(1L))
                    .thenReturn(evidence(Enums.EvidenceStatus.PENDING_REVIEW.getCode()));
            when(flowMapper.selectByEvidenceId(1L)).thenReturn(List.of());

            ReviewSuggestion fresh = new ReviewSuggestion();
            fresh.setSource("RULE");
            fresh.setHints(List.of(ReviewHint.info("新提示", "d", "b")));
            when(reviewAssistant.suggest(any())).thenReturn(fresh);

            ReviewSuggestion r = service.suggest(1L);

            assertThat(r.isCached()).isFalse();
            assertThat(r.getHints()).hasSize(1);

            ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
            verify(valueOps).set(key.capture(), any(), eq(600L), eq(TimeUnit.SECONDS));
            // 版本因子：证据ID、状态1（待详细复核）、驳回0次、可靠性4
            assertThat(key.getValue()).isEqualTo("audit:ai:review:1:1:0:4");
        }
    }

    @Nested
    @DisplayName("上下文组装")
    class ContextAssembly {

        @Test
        @DisplayName("驳回次数与最近意见取对，且风险等级来自项目")
        void buildContext() {
            // 证据在第 2 级，必须用有二级复核权的部门经理登录，否则先被权限拦住
            loginAs(8L, Enums.Role.MANAGER);
            when(evidenceMapper.selectById(1L))
                    .thenReturn(evidence(Enums.EvidenceStatus.PENDING_GENERAL.getCode()));

            AuditIssue issue = new AuditIssue();
            issue.setIssueTitle("应收账款存在性");
            issue.setRiskPoint("账龄划分可能被人为调整");
            when(issueMapper.selectById(20L)).thenReturn(issue);

            AuditProject project = new AuditProject();
            project.setRiskLevel(3);
            when(projectMapper.selectById(10L)).thenReturn(project);

            FlowVO submit = new FlowVO();
            submit.setAction("SUBMIT");
            FlowVO reject = new FlowVO();
            reject.setAction("REJECT_L1");
            reject.setReviewLevel(1);
            reject.setComment("回函金额与账面不符");
            FlowVO approve = new FlowVO();
            approve.setAction("APPROVE_L1");
            approve.setReviewLevel(1);
            approve.setComment("已核对一致");
            when(flowMapper.selectByEvidenceId(1L)).thenReturn(List.of(submit, reject, approve));

            when(reviewAssistant.suggest(any())).thenReturn(new ReviewSuggestion());

            service.suggest(1L);

            ArgumentCaptor<ReviewContext> captor = ArgumentCaptor.forClass(ReviewContext.class);
            verify(reviewAssistant).suggest(captor.capture());
            ReviewContext ctx = captor.getValue();

            assertThat(ctx.getRejectCount()).isEqualTo(1);
            assertThat(ctx.getProjectRiskLevel()).isEqualTo(3);
            assertThat(ctx.getIssueTitle()).isEqualTo("应收账款存在性");
            assertThat(ctx.getCurrentLevel()).isEqualTo(2);
            assertThat(ctx.getCurrentLevelName()).isEqualTo("一般复核");
            assertThat(ctx.getReliabilityGrade()).isEqualTo("A");
            assertThat(ctx.isHasAttachment()).isTrue();
            // 最近意见倒序：最新的"已核对一致"在前
            assertThat(ctx.getRecentComments()).hasSize(2);
            assertThat(ctx.getRecentComments().get(0)).contains("已核对一致");
            assertThat(ctx.getRecentComments().get(1)).contains("回函金额与账面不符");
        }
    }
}
