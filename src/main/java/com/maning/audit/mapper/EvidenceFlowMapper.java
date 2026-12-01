package com.maning.audit.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.maning.audit.entity.EvidenceFlow;
import com.maning.audit.vo.FlowVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 证据流转记录 Mapper
 */
public interface EvidenceFlowMapper extends BaseMapper<EvidenceFlow> {

    /** 某证据的完整流转链（按时间正序，用于时间轴展示） */
    List<FlowVO> selectByEvidenceId(@Param("evidenceId") Long evidenceId);

    /**
     * 统计某用户在该证据的<b>其它复核级别</b>上执行过复核动作的次数（通过与驳回都算）。
     *
     * <p>服务于「级别独立性」校验：三级复核要求不同级别由不同人员执行，
     * 同一个人在两个级别上都签过字，第三级的交叉验证就名存实亡。
     * 用 review_level 字段直接过滤（IS NOT NULL 排除创建/提交这类非复核动作），
     * 不去解析 action 字符串 —— 字段冗余就是为了这一刻的查询直白。
     *
     * <p>只排除"当前级别"：同级别在驳回→重新提交后的新一轮复核允许再来，
     * 独立性约束针对的是"一个人顶替多个岗位"，不是"不许复审同一岗位"。
     */
    int countOtherLevelReview(@Param("evidenceId") Long evidenceId,
                              @Param("userId") Long userId,
                              @Param("currentLevel") Integer currentLevel);
}
