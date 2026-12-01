package com.maning.audit.controller;

import com.maning.audit.ai.ReviewAction;
import com.maning.audit.ai.ReviewComment;
import com.maning.audit.ai.ReviewSuggestion;
import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.PageResult;
import com.maning.audit.annotation.Log;
import com.maning.audit.common.result.Result;
import com.maning.audit.common.result.ResultCode;
import com.maning.audit.dto.EvidenceQuery;
import com.maning.audit.dto.EvidenceSaveDTO;
import com.maning.audit.dto.ReviewDTO;
import com.maning.audit.service.EvidenceService;
import com.maning.audit.service.ReviewAssistService;
import com.maning.audit.vo.EvidenceVO;
import com.maning.audit.vo.FlowVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 审计证据接口 —— 核心业务
 *
 * <p>RESTful 风格的状态流转为什么用 PUT /{id}/submit 而不是
 * POST /{id}/submit 或者 PUT /{id}?action=submit：
 * ① 用子资源路径表达"动作"，语义清晰
 * ② 用 PUT 表示幂等（重复提交应该被状态校验拦住，不会产生多次效果）
 * 严格来说动作型接口不算纯 REST，但这是业界最通用、最不别扭的写法。
 */
@Tag(name = "04-审计证据", description = "证据采集、提交、复核（状态机核心）")
@RestController
@RequestMapping("/evidence")
@RequiredArgsConstructor
public class EvidenceController {

    private final EvidenceService evidenceService;
    private final ReviewAssistService reviewAssistService;

    @Operation(summary = "分页查询证据",
            description = "支持按项目/事项/状态/类型/可靠性过滤；onlyMine=true 只看自己提交的；todoOnly=true 看待我复核的")
    @GetMapping("/page")
    public Result<PageResult<EvidenceVO>> page(EvidenceQuery query) {
        return Result.success(evidenceService.page(query));
    }

    @Operation(summary = "证据详情")
    @GetMapping("/{id}")
    public Result<EvidenceVO> detail(@PathVariable Long id) {
        return Result.success(evidenceService.detail(id));
    }

    @Log(module = "审计证据", value = "新增证据")
    @Operation(summary = "新增证据", description = "初始状态为草稿")
    @PostMapping
    public Result<Long> save(@Valid @RequestBody EvidenceSaveDTO dto) {
        return Result.success("创建成功", evidenceService.save(dto));
    }

    @Log(module = "审计证据", value = "修改证据")
    @Operation(summary = "修改证据", description = "只有草稿/已驳回状态可改")
    @PutMapping
    public Result<Void> update(@Valid @RequestBody EvidenceSaveDTO dto) {
        evidenceService.update(dto);
        return Result.success("修改成功", null);
    }

    @Log(module = "审计证据", value = "删除证据")
    @Operation(summary = "删除证据", description = "只有草稿/已驳回状态可删")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        evidenceService.delete(id);
        return Result.success("删除成功", null);
    }

    @Log(module = "审计证据", value = "提交复核")
    @Operation(summary = "提交复核", description = "草稿/已驳回 -> 待复核；必须已上传附件")
    @PutMapping("/{id}/submit")
    public Result<Void> submit(@PathVariable Long id) {
        evidenceService.submit(id);
        return Result.success("已提交复核", null);
    }

    @Log(module = "审计证据", value = "复核通过")
    @Operation(summary = "复核通过（逐级推进）",
            description = "一级通过→待一般复核→二级通过→待重点复核→三级通过→已确认。"
                    + "每个级别由对应岗位操作：项目负责人/部门经理/主任会计师")
    @PutMapping("/{id}/approve")
    public Result<String> approve(@PathVariable Long id,
                                  @RequestBody(required = false) ReviewDTO dto) {
        String nextStage = evidenceService.approve(id, dto == null ? null : dto.getComment());
        return Result.success(nextStage, nextStage);
    }

    @Log(module = "审计证据", value = "复核驳回")
    @Operation(summary = "复核驳回", description = "任意一级驳回都退回编制人；复核意见必填")
    @PutMapping("/{id}/reject")
    public Result<Void> reject(@PathVariable Long id,
                               @Valid @RequestBody ReviewDTO dto) {
        evidenceService.reject(id, dto.getComment());
        return Result.success("已驳回", null);
    }

    @Operation(summary = "证据流转时间轴", description = "完整留痕记录，按时间正序")
    @GetMapping("/{id}/flows")
    public Result<List<FlowVO>> flows(@PathVariable Long id) {
        return Result.success(evidenceService.flowList(id));
    }

    /**
     * AI 复核提示
     *
     * <p>为什么用 GET 而不是 POST：它是只读操作（不改任何业务数据），
     * 幂等，可以被浏览器缓存和预取。虽然内部可能触发一次模型调用，
     * 但"调用成本"不是 REST 语义要考虑的事。
     *
     * <p>为什么加 @Log：AI 参与审计判断是敏感操作。
     * 谁在什么时候、对哪条证据、请求过 AI 提示，必须能追溯 ——
     * 这是 AI 治理的基本要求，也是"AI 不替代人"的制度保障：
     * 事后检查底稿时，能分清哪些判断有人工痕迹、哪些曾被 AI 提示影响。
     */
    @Log(module = "AI复核助手", value = "生成复核提示")
    @Operation(summary = "AI 复核提示",
            description = "依据证据事实与审计准则生成复核关注点。默认走本地规则引擎；"
                    + "配置 audit.ai.enabled=true 后走大模型，调用失败自动降级。"
                    + "结果仅供参考，不构成审计结论")
    @GetMapping("/{id}/review-assistant")
    public Result<ReviewSuggestion> reviewAssistant(@PathVariable Long id) {
        return Result.success(reviewAssistService.suggest(id));
    }

    /**
     * AI 起草复核意见。
     *
     * <p>和 {@code /review-assistant} 的区别：那个是"告诉我该看什么"，
     * 这个是"替我把话写出来"。复核人点了通过/驳回之后调一次，拿到草稿填进意见框，
     * 改两个字就能提交 —— 省掉的是手打一段公文的时间。
     *
     * <p><b>action 由前端传入，不由模型推断</b>：通过还是驳回是人已经定了的，
     * AI 只负责顺着这个方向措辞。这是 AI 不越界的关键 ——
     * 让它自己判断"该不该通过"，就等于把职业判断外包出去了。
     *
     * <p>为什么也加 @Log：这段文字会被贴进 evidence_flow 成为底稿的一部分，
     * 事后必须能查到"这条意见是 AI 起草的还是人写的"。
     */
    @Log(module = "AI复核助手", value = "起草复核意见")
    @Operation(summary = "AI 起草复核意见",
            description = "根据证据事实与人已选定的动作（APPROVE/REJECT）生成一段复核意见草稿。"
                    + "模型不可用时降级为模板拼接。草稿须由复核人核对后提交")
    @GetMapping("/{id}/review-comment")
    public Result<ReviewComment> reviewComment(@PathVariable Long id,
                                               @RequestParam String action) {
        return Result.success(reviewAssistService.draftComment(id, parseAction(action)));
    }

    /**
     * 非法 action 转成业务异常。
     *
     * <p>不在全局异常处理器里统一接 IllegalArgumentException ——
     * 那会把"代码写错了"和"用户传错参数"混成同一个 400，出问题时分不清是谁的锅。
     */
    private static ReviewAction parseAction(String action) {
        try {
            return ReviewAction.of(action);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, e.getMessage());
        }
    }


    @Log(module = "审计证据", value = "导出证据清单")
    @Operation(summary = "导出证据清单 Excel", description = "按当前查询条件导出，最多5000条")
    @GetMapping("/export")
    public void export(EvidenceQuery query, jakarta.servlet.http.HttpServletResponse response) {
        evidenceService.exportExcel(query, response);
    }

    @Log(module = "审计证据", value = "重算可靠性等级")
    @Operation(summary = "按准则 1301 号五原则重算全部证据的可靠性等级",
            description = "评级规则调整后使用。返回发生变化的记录数")
    @PostMapping("/recalculate-reliability")
    public Result<Integer> recalculateReliability() {
        return Result.success(evidenceService.recalculateAllReliability());
    }
}
