-- =====================================================================
-- 增量补丁：把演示数据同步到「已经存在」的库里
--
-- 为什么需要这个文件：
--   schema.sql / data.sql 只在 MySQL 容器「首次初始化空数据目录」时执行
--   （docker-entrypoint-initdb.d 的约定）。库里已经有表之后，再改 data.sql
--   不会自动生效——重启容器也不会，必须删卷重建才会重跑。
--
--   而删卷重建会丢掉所有手工造的数据，所以老库用这份补丁走增量。
--
-- 用法（两个库都适用）：
--   本机原生 MySQL 3306：
--     mysql -uroot -p -h127.0.0.1 -P3306 --default-character-set=utf8mb4 < upgrade-2026-12-01-demo-data.sql
--   Docker 里的 MySQL 3307：
--     mysql -uroot -p123456 -h127.0.0.1 -P3307 --default-character-set=utf8mb4 < upgrade-2026-12-01-demo-data.sql
--
-- 幂等性：计划表按 sampling_no 判重、明细表按「该计划下有没有明细」判重，
--   重复执行不会插出第二份。唯一会被覆盖的是控制名/科目名这两个展示字段。
--
-- 注意：这是演示数据补丁，正式库不要跑。真实事务所的抽样计划应当由
--   审计人员在页面上新建，由系统算出样本量并留痕。
-- =====================================================================
SET NAMES utf8mb4;
USE audit_evidence;

-- ---------------------------------------------------------------------
-- 1. 修掉历史流转记录里的开发者姓名
--
-- 种子数据里 admin 的姓名早就改成了虚构的「林远」，
-- 但 evidence_flow 是按当时姓名冗余存了一份 operator_name 快照，
-- 所以库里的旧记录还留着原名。这里一并改掉，否则「证据流转」页面
-- 上会同时出现「林远」和原名两个名字，看起来像两个人。
-- ---------------------------------------------------------------------
UPDATE evidence_flow SET operator_name = '林远' WHERE operator_name = '马宁';

-- ---------------------------------------------------------------------
-- 2. 属性抽样：控制测试（偏差率）
-- ---------------------------------------------------------------------
INSERT INTO audit_sampling (id, sampling_no, project_id, issue_id, control_name, population_size, tolerable_rate, expected_rate, confidence_level, method, sample_size, allowed_deviations, is_census, checked_count, deviation_count, deviation_rate, conclusion, basis, create_by)
SELECT 1001, 'SP20260001', 1, 1, '存货盘点与账实核对控制（盘点表须仓储主管与财务人员双人签字）', 200, 0.0500, 0.0000, 'NINETY_FIVE', 'STATISTICAL', 59, 0, 0, 18, 1, 0.0556, 0, '总体 200 项 · 可容忍偏差率 5.00% · 预期偏差率 0.00% · 置信水平 95% → 样本量 59 项（允许偏差 0 项，超出则判定控制不可信赖）', 1
WHERE NOT EXISTS (SELECT 1 FROM audit_sampling WHERE sampling_no = 'SP20260001' AND deleted = 0);

-- 老库里若已存在同编号计划，把展示字段对齐（早先版本挂在项目下但没有关联事项）
UPDATE audit_sampling
SET issue_id     = 1,
    control_name = '存货盘点与账实核对控制（盘点表须仓储主管与财务人员双人签字）',
    basis        = '总体 200 项 · 可容忍偏差率 5.00% · 预期偏差率 0.00% · 置信水平 95% → 样本量 59 项（允许偏差 0 项，超出则判定控制不可信赖）'
WHERE sampling_no = 'SP20260001' AND deleted = 0;

SET @sp_id := (SELECT id FROM audit_sampling WHERE sampling_no = 'SP20260001' AND deleted = 0 LIMIT 1);

INSERT INTO audit_sampling_item (id, sampling_id, seq_no, voucher_no, voucher_date, amount, deviation, deviation_desc, checked_time)
WITH RECURSIVE seq(n) AS (
    SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 59
)
SELECT 10000 + n,
       @sp_id,
       n,
       CONCAT('PD-2026-', LPAD(n, 4, '0')),
       DATE_ADD('2026-08-01', INTERVAL n DAY),
       ROUND(8000 + (n * 1370) % 52000 + n * 3.17, 2),
       CASE WHEN n <= 18 THEN (CASE WHEN n = 7 THEN 1 ELSE 0 END) ELSE NULL END,
       CASE WHEN n = 7 THEN '盘点表仅有制表人签字，缺少仓储主管复核签字' ELSE NULL END,
       CASE WHEN n <= 18 THEN DATE_ADD('2026-11-25 09:00:00', INTERVAL n MINUTE) ELSE NULL END
FROM seq
WHERE NOT EXISTS (SELECT 1 FROM audit_sampling_item WHERE sampling_id = @sp_id)
  AND @sp_id IS NOT NULL;

-- 明细补齐后，把「已检查/偏差数」与明细对齐（老库里这两个字段可能是 0）
UPDATE audit_sampling s
SET s.checked_count   = (SELECT COUNT(*) FROM audit_sampling_item i WHERE i.sampling_id = s.id AND i.deleted = 0 AND i.deviation IS NOT NULL),
    s.deviation_count = (SELECT COUNT(*) FROM audit_sampling_item i WHERE i.sampling_id = s.id AND i.deleted = 0 AND i.deviation = 1),
    s.deviation_rate  = CASE
        WHEN (SELECT COUNT(*) FROM audit_sampling_item i WHERE i.sampling_id = s.id AND i.deleted = 0 AND i.deviation IS NOT NULL) = 0 THEN NULL
        ELSE ROUND((SELECT COUNT(*) FROM audit_sampling_item i WHERE i.sampling_id = s.id AND i.deleted = 0 AND i.deviation = 1) /
                   (SELECT COUNT(*) FROM audit_sampling_item i WHERE i.sampling_id = s.id AND i.deleted = 0 AND i.deviation IS NOT NULL), 4)
    END
WHERE s.sampling_no = 'SP20260001' AND s.deleted = 0;

-- ---------------------------------------------------------------------
-- 3. 变量抽样：实质性程序（错报金额）
-- ---------------------------------------------------------------------
INSERT INTO audit_variable_sampling (id, sampling_no, project_id, issue_id, account_name, population_book_value, population_size, tolerable_misstatement, expected_misstatement, assumed_std_dev, confidence_level, method, sample_size, is_pilot, checked_count, conclusion, basis, create_by)
SELECT 2001, 'VS20260001', 1, 1, '存货（期末余额）', 1000000.00, 200, 50000.00, 0.00, NULL, 'NINETY_FIVE', 'DIFFERENCE', 30, 1, 10, 0, '未提供预估标准差 → 按试点样本抽取 30 项；取得实际标准差后系统重算正式样本量。总体 200 项，可容忍错报 50000.00 元，置信水平 95%', 1
WHERE NOT EXISTS (SELECT 1 FROM audit_variable_sampling WHERE sampling_no = 'VS20260001' AND deleted = 0);

UPDATE audit_variable_sampling
SET issue_id     = 1,
    account_name = '存货（期末余额）',
    basis        = '未提供预估标准差 → 按试点样本抽取 30 项；取得实际标准差后系统重算正式样本量。总体 200 项，可容忍错报 50000.00 元，置信水平 95%'
WHERE sampling_no = 'VS20260001' AND deleted = 0;

SET @vs_id := (SELECT id FROM audit_variable_sampling WHERE sampling_no = 'VS20260001' AND deleted = 0 LIMIT 1);

INSERT INTO audit_variable_sampling_item (id, sampling_id, seq_no, voucher_no, voucher_date, book_value, audited_value, misstatement, remark, checked_time)
WITH RECURSIVE seq(n) AS (
    SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 30
)
SELECT 20000 + n,
       @vs_id,
       n,
       CONCAT('KC-2026-', LPAD(n, 4, '0')),
       DATE_ADD('2026-08-01', INTERVAL n * 2 DAY),
       ROUND(1000 + (n * 1370) % 40000, 2),
       CASE WHEN n <= 10 THEN ROUND(1000 + (n * 1370) % 40000, 2) - IF(n = 4, 120, 0) ELSE NULL END,
       CASE WHEN n <= 10 THEN IF(n = 4, 120.00, 0.00) ELSE NULL END,
       CASE WHEN n = 4 THEN '暂估入库未及时冲回，账面高估 120.00 元'
            WHEN n <= 10 THEN '账证核对一致'
            ELSE NULL END,
       CASE WHEN n <= 10 THEN DATE_ADD('2026-11-26 14:00:00', INTERVAL n MINUTE) ELSE NULL END
FROM seq
WHERE NOT EXISTS (SELECT 1 FROM audit_variable_sampling_item WHERE sampling_id = @vs_id)
  AND @vs_id IS NOT NULL;

UPDATE audit_variable_sampling v
SET v.checked_count = (SELECT COUNT(*) FROM audit_variable_sampling_item i WHERE i.sampling_id = v.id AND i.deleted = 0 AND i.audited_value IS NOT NULL)
WHERE v.sampling_no = 'VS20260001' AND v.deleted = 0;

-- ---------------------------------------------------------------------
-- 4. 执行结果自检：数字和明细必须对得上
-- ---------------------------------------------------------------------
SELECT '同步完成' AS result,
       (SELECT COUNT(*) FROM evidence_flow WHERE operator_name = '马宁')            AS leftover_old_name,
       (SELECT COUNT(*) FROM audit_sampling_item WHERE sampling_id = @sp_id)        AS sp_items,
       (SELECT checked_count FROM audit_sampling WHERE id = @sp_id)                 AS sp_checked,
       (SELECT deviation_count FROM audit_sampling WHERE id = @sp_id)               AS sp_deviations,
       (SELECT COUNT(*) FROM audit_variable_sampling_item WHERE sampling_id = @vs_id) AS vs_items,
       (SELECT checked_count FROM audit_variable_sampling WHERE id = @vs_id)        AS vs_checked;
