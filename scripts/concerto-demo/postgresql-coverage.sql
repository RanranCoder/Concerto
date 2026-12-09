-- Extend the existing fictional tenant, including the copy imported from MySQL.
\set ON_ERROR_STOP on
\if :{?demo_seed_transaction}
\else
BEGIN;
\endif
SET LOCAL search_path TO pams;
SET LOCAL client_encoding TO 'UTF8';
SET LOCAL TIME ZONE 'Asia/Shanghai';
SET LOCAL lock_timeout TO '10s';

\if :{?demo_database}
\else
\set demo_database pams_concerto_demo
\endif
SELECT set_config('concerto.demo_database', :'demo_database', true) AS selected_database \gset
DO $$
BEGIN
    IF current_database() <> current_setting('concerto.demo_database') THEN
        RAISE EXCEPTION 'Select the exact database with the fictional Concerto demo organization';
    END IF;
END
$$;

-- Require the exact demo tenant, its original owner, and the seeded activity names.
SELECT o.id AS org, u.id AS actor, u.real_name AS actor_name
FROM organization o JOIN sys_user u ON u.org_id = o.id AND u.id = o.owner_user_id
WHERE o.name = '协奏演示组织' AND o.deleted = 0 AND o.status = 1
  AND u.username = 'admin' AND u.student_no = '20260001' AND u.status = 1 AND u.deleted = 0
FOR UPDATE OF o \gset
SELECT id AS volunteer_activity_id, start_date AS volunteer_date
FROM activity WHERE org_id = :org AND name = '示例｜党员先锋志愿服务日' AND deleted = 0 \gset
SELECT id AS contest_id FROM activity
WHERE org_id = :org AND name = '示例｜党建知识竞赛' AND deleted = 0 \gset
SELECT id AS org_dept FROM sys_department WHERE org_id = :org AND name = '组织部' \gset
SELECT CASE WHEN EXTRACT(MONTH FROM CURRENT_DATE) >= 8 THEN EXTRACT(YEAR FROM CURRENT_DATE)::int
            ELSE EXTRACT(YEAR FROM CURRENT_DATE)::int - 1 END AS school_year \gset
SELECT format('%s-%s-%s', :school_year, :school_year + 1,
              CASE WHEN EXTRACT(MONTH FROM CURRENT_DATE) >= 8 THEN 1 ELSE 2 END) AS term \gset

-- Add a current-week calendar event and workflow examples linked to it.
INSERT INTO activity (org_id, name, theme, type, status, start_date, end_date, location, organizer,
                      target_audience, host, leader, description, created_by, owner_unit_id)
SELECT :org, '演示｜校园协作主题团日', '从校园需求到志愿行动', 'DATE', 'EXECUTING',
       CURRENT_DATE, CURRENT_DATE + 2, '学生发展中心 204', '协奏演示组织', '演示团员与志愿者',
       :'actor_name', :'actor_name', '虚构演示活动。收集校园服务需求，讨论行动方案并分配任务。', :actor, :org_dept
WHERE NOT EXISTS (SELECT 1 FROM activity WHERE org_id = :org AND name = '演示｜校园协作主题团日');
SELECT id AS workshop, start_date AS workshop_date FROM activity
WHERE org_id = :org AND name = '演示｜校园协作主题团日' AND deleted = 0 \gset

INSERT INTO activity_plan (org_id, activity_id, version, background, purpose, content, flow, notice, emergency,
                           budget, status, owner_id, submitter_id)
SELECT :org, :workshop, 1, '汇总同学在校园活动中遇到的具体问题。', '形成两项可执行的服务计划。',
       '分组讨论校园服务需求，由组长记录优先级与落实人。', '签到、主题交流、小组汇报、确认分工。',
       '记录讨论结论，避免登记同学的私人信息。', '如场地临时不可用，改在学生发展中心 102。',
       '便签与记录表 80 元。', 'DRAFT', :actor, :actor
WHERE NOT EXISTS (SELECT 1 FROM activity_plan WHERE org_id = :org AND activity_id = :workshop);

INSERT INTO activity_agenda (org_id, activity_id, step_no, title, remark)
SELECT :org, :workshop, item.step, item.title, item.remark
FROM (VALUES (1, '签到和材料发放', '14:00 开始'), (2, '服务需求讨论', '每组记录两条需求'),
             (3, '汇报与分工', '确认牵头人和完成日期')) AS item(step, title, remark)
WHERE NOT EXISTS (SELECT 1 FROM activity_agenda WHERE org_id = :org AND activity_id = :workshop);

INSERT INTO task (org_id, activity_id, name, dept_id, assignee_user_id, assignee, start_date, end_date,
                  progress, status, priority, description)
SELECT :org, :workshop, item.name, :org_dept, :actor, :'actor_name', :'workshop_date'::date - 2,
       :'workshop_date'::date + item.due_offset, item.progress, item.status, item.priority, item.description
FROM (VALUES ('收集校园服务需求', 0, 100, 'DONE', 1, '整理不同小组提出的问题。'),
             ('确认两个志愿服务主题', 1, 50, 'DOING', 2, '逐项确认场地与参加人数。'),
             ('归档签到和会议纪要', 2, 0, 'TODO', 1, '提交签到情况及后续分工。'))
     AS item(name, due_offset, progress, status, priority, description)
WHERE NOT EXISTS (SELECT 1 FROM task WHERE org_id = :org AND activity_id = :workshop AND name = item.name);

INSERT INTO seat_layout (org_id, activity_id, name, rows, cols, aisle_cols, seat_data, color_labels, created_by)
SELECT :org, :workshop, '演示｜204 交流教室', 4, 6, '3',
       jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
           'row', r, 'col', c, 'type', CASE WHEN c = 3 THEN 'aisle' ELSE 'seat' END,
           'label', CASE WHEN c <> 3 THEN format('%s-%s', r, c) END,
           'color', CASE WHEN r = 1 AND c <> 3 THEN '#cbe4ff' END,
           'state', CASE WHEN r = 1 AND c = 1 THEN 'LOCKED' END,
           'personName', CASE WHEN r = 1 AND c = 1 THEN :'actor_name' END)) ORDER BY r, c)::text,
       '[{"color":"#cbe4ff","label":"工作人员"}]', :actor
FROM generate_series(1, 4) AS r CROSS JOIN generate_series(1, 6) AS c
HAVING NOT EXISTS (SELECT 1 FROM seat_layout WHERE org_id = :org AND activity_id = :workshop);

INSERT INTO article (org_id, activity_id, title, summary, content, article_type, status, author_id)
SELECT :org, :workshop, item.title, item.summary, item.content, item.kind, item.status, :actor
FROM (VALUES ('演示｜校园协作团日预告', '主题安排与参与须知', '<p>本周在学生发展中心交流校园服务需求。请携带一条观察和一个建议。</p>', 'PREHEAT', 'PENDING'),
             ('演示｜校园协作团日回顾', '小组讨论和后续分工', '<p>各小组梳理校园服务需求，形成可跟进的行动清单。</p>', 'REPORT', 'DRAFT'))
     AS item(title, summary, content, kind, status)
WHERE NOT EXISTS (SELECT 1 FROM article WHERE org_id = :org AND activity_id = :workshop AND title = item.title);
INSERT INTO news (org_id, activity_id, title, subtitle, content, author_id, status)
SELECT :org, :workshop, '演示｜学生骨干共议校园志愿计划', '从两项具体需求着手',
       '<p>各小组围绕校园服务展开讨论，明确宣传、招募和归档分工。</p>', :actor, 'DRAFT'
WHERE NOT EXISTS (SELECT 1 FROM news WHERE org_id = :org AND activity_id = :workshop AND title = '演示｜学生骨干共议校园志愿计划');

-- Visible from both the organization schedule and the owner's personal schedule.
INSERT INTO schedule (org_id, schedule_type, activity_id, week_no, weekday, session_name, location, schedule_date,
                      notes, start_time, end_time, status, source, semester, dept_id, dept_name)
SELECT :org, item.kind, item.activity, EXTRACT(WEEK FROM item.day), EXTRACT(ISODOW FROM item.day),
       item.title, item.place, item.day, item.notes, item.starts, item.ends, item.status, 'MANUAL', :'term', :org_dept, '组织部'
FROM (VALUES ('ACTIVITY', :workshop, :'workshop_date'::date, '演示｜团日场务', '学生发展中心 204',
              '核对签到表和投影设备', TIME '14:00', TIME '16:00', 'PUBLISHED'),
             ('ACTIVITY', :workshop, :'workshop_date'::date + 1, '演示｜团日材料整理', '学生发展中心 204',
              '整理各小组材料，待负责人发布', TIME '15:00', TIME '16:00', 'DRAFT'),
             ('ARCHIVE', NULL, :'workshop_date'::date + 2, '演示｜档案室值班', '组织办公室',
              '整理志愿服务确认单与会议纪要', TIME '09:00', TIME '11:00', 'PUBLISHED'))
     AS item(kind, activity, day, title, place, notes, starts, ends, status)
WHERE NOT EXISTS (SELECT 1 FROM schedule WHERE org_id = :org AND session_name = item.title);

INSERT INTO schedule_person (org_id, schedule_id, user_id, person_name, is_primary)
SELECT :org, s.id, u.id, u.real_name, CASE WHEN u.id = :actor THEN 1 ELSE 0 END
FROM schedule s JOIN sys_user u ON u.org_id = s.org_id
WHERE s.org_id = :org AND s.session_name IN ('演示｜团日场务', '演示｜团日材料整理', '演示｜档案室值班')
  AND u.username IN ('admin', 'org', 'org01', 'sec01') AND u.deleted = 0 AND u.status = 1
  AND NOT EXISTS (SELECT 1 FROM schedule_person p WHERE p.org_id = :org AND p.schedule_id = s.id AND p.user_id = u.id);

INSERT INTO attendance (org_id, schedule_id, person_id, person_name, student_no, status, status_source)
SELECT :org, s.id, u.id, u.real_name, u.student_no, 'PENDING', 'AUTO'
FROM schedule s JOIN schedule_person p ON p.org_id = s.org_id AND p.schedule_id = s.id
JOIN sys_user u ON u.org_id = p.org_id AND u.id = p.user_id
WHERE s.org_id = :org AND s.session_name IN ('演示｜团日场务', '演示｜档案室值班') AND s.status = 'PUBLISHED'
  AND NOT EXISTS (SELECT 1 FROM attendance a WHERE a.org_id = :org AND a.schedule_id = s.id AND a.person_id = u.id);

INSERT INTO schedule_config (org_id, period, start_time, end_time, label)
SELECT :org, slot.period, slot.starts, slot.ends, slot.label
FROM (VALUES (1, TIME '08:00', TIME '09:40', '第1-2节'),
             (2, TIME '10:00', TIME '11:40', '第3-4节'),
             (3, TIME '14:00', TIME '15:40', '第5-6节'),
             (4, TIME '16:00', TIME '17:40', '第7-8节'),
             (5, TIME '19:00', TIME '20:40', '第9-10节')) AS slot(period, starts, ends, label)
WHERE NOT EXISTS (SELECT 1 FROM schedule_config WHERE org_id = :org);

INSERT INTO course_schedule (org_id, user_id, semester, day_of_week, period, course_name, created_at, updated_at)
SELECT :org, u.id, :'term', cell.day, cell.period, cell.course, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM sys_user u CROSS JOIN (VALUES (1, 1, '大学英语'), (2, 2, '公共写作'), (3, 3, '综合实践'),
                                   (4, 4, '数据素养'), (5, 2, '体育')) AS cell(day, period, course)
WHERE u.org_id = :org AND u.student_no BETWEEN '20260001' AND '20260016' AND u.deleted = 0 AND u.status = 1
  AND NOT EXISTS (SELECT 1 FROM course_schedule c WHERE c.org_id = :org AND c.user_id = u.id AND c.semester = :'term'
                  AND c.day_of_week = cell.day AND c.period = cell.period);

INSERT INTO course_schedule_submission (org_id, user_id, semester, submitted_at)
SELECT DISTINCT :org, c.user_id, :'term', CURRENT_TIMESTAMP FROM course_schedule c
JOIN sys_user u ON u.org_id = c.org_id AND u.id = c.user_id
WHERE c.org_id = :org AND c.semester = :'term' AND u.student_no BETWEEN '20260001' AND '20260016' AND u.deleted = 0
ON CONFLICT DO NOTHING;

-- Published availability uses the same JSON shape as the upload workflow, from the seeded course cells.
WITH availability AS (
    SELECT d.id AS dept_id, d.name AS dept_name, p.period, day.no,
           COALESCE(jsonb_agg(jsonb_build_object('name', u.real_name, 'freeWeeks', '1-18') ORDER BY u.id)
                    FILTER (WHERE u.id IS NOT NULL), '[]'::jsonb) AS people
    FROM sys_department d CROSS JOIN generate_series(1, 5) AS day(no) CROSS JOIN generate_series(1, 5) AS p(period)
    LEFT JOIN sys_user u ON u.org_id = d.org_id AND u.dept_id = d.id AND u.deleted = 0 AND u.status = 1
      AND u.student_no BETWEEN '20260001' AND '20260016'
      AND NOT EXISTS (SELECT 1 FROM course_schedule c WHERE c.org_id = :org AND c.user_id = u.id AND c.semester = :'term'
                      AND c.day_of_week = day.no AND c.period = p.period)
    WHERE d.org_id = :org AND d.name IN ('主任', '组织部', '宣传部', '秘书处')
    GROUP BY d.id, d.name, p.period, day.no
), periods AS (
    SELECT dept_id, dept_name, period, jsonb_object_agg(no, people) AS days FROM availability
    GROUP BY dept_id, dept_name, period
)
INSERT INTO no_class_schedule (org_id, dept_id, dept_name, semester, grid_json, created_at)
SELECT :org, dept_id, dept_name, :'term', jsonb_agg(jsonb_build_object(
           'period', period, 'label', format('第 %s 节', period),
           'halfDay', CASE WHEN period <= 2 THEN '上午' ELSE '下午' END, 'days', days) ORDER BY period)::text,
       CURRENT_TIMESTAMP
FROM periods GROUP BY dept_id, dept_name ON CONFLICT (org_id, dept_id, semester) DO NOTHING;

-- Keep the legacy pack settings and the runtime pack registry in sync for the demo owner.
INSERT INTO org_domain_pack (org_id, pack_code, enabled, activation_version)
VALUES (:org, 'youth', 1, 1), (:org, 'volunteer', 1, 1)
ON CONFLICT (org_id, pack_code) DO UPDATE SET enabled = 1, activation_version = org_domain_pack.activation_version + 1
WHERE org_domain_pack.enabled = 0;
UPDATE organization SET enabled_packs = COALESCE(enabled_packs, '[]'::jsonb) || jsonb_build_array('youth')
WHERE id = :org AND NOT COALESCE(enabled_packs, '[]'::jsonb) ? 'youth';
UPDATE organization SET enabled_packs = COALESCE(enabled_packs, '[]'::jsonb) || jsonb_build_array('volunteer')
WHERE id = :org AND NOT COALESCE(enabled_packs, '[]'::jsonb) ? 'volunteer';

INSERT INTO sys_department (org_id, parent_id, name, unit_type, code, level, path, sort_order)
SELECT :org, d.id, '协奏演示团支部', '团支部', 'DEMO_YOUTH', d.level + 1, d.path, 20
FROM sys_department d WHERE d.id = :org_dept AND d.org_id = :org
ON CONFLICT (org_id, name) DO NOTHING;
SELECT id AS branch FROM sys_department WHERE org_id = :org AND name = '协奏演示团支部' AND code = 'DEMO_YOUTH' \gset
UPDATE sys_department SET path = (SELECT p.path FROM sys_department p WHERE p.org_id = :org AND p.id = :org_dept) || '/' || id
WHERE org_id = :org AND id = :branch AND parent_id = :org_dept
  AND path IS DISTINCT FROM (SELECT p.path FROM sys_department p WHERE p.org_id = :org AND p.id = :org_dept) || '/' || id;

WITH added AS (
    INSERT INTO youth_member (org_id, member_id, branch_id, duty, joined_on)
    SELECT :org, m.id, :branch, CASE WHEN m.student_no = '20260005' THEN '支部书记' ELSE '团员' END,
           :'workshop_date'::date - 75
    FROM member m JOIN member_session s ON s.org_id = m.org_id AND s.id = m.session_id AND s.is_current = 1 AND s.deleted = 0
    WHERE m.org_id = :org AND m.student_no BETWEEN '20260005' AND '20260010' AND m.deleted = 0 AND m.status = 'ACTIVE'
    ON CONFLICT (org_id, member_id) DO NOTHING RETURNING id
)
INSERT INTO youth_branch_change (org_id, youth_member_id, to_branch_id, actor_id)
SELECT :org, id, :branch, :actor FROM added;

INSERT INTO youth_life (org_id, activity_id, branch_id, kind, agenda, minutes, archived_by, archived_at, version)
VALUES (:org, :workshop, :branch, 'THEME_DAY', E'介绍校园服务需求\n小组讨论\n汇总服务主题', NULL, NULL, NULL, 0),
       (:org, :volunteer_activity_id, :branch, 'GROUP', E'分配服务区域\n核对值班和签到\n交流经验',
        '各组完成现场服务，会议确认收集反馈与后续安排。', :actor, :'volunteer_date'::date + TIME '16:30', 1)
ON CONFLICT (org_id, activity_id) DO NOTHING;

WITH added AS (
    INSERT INTO youth_case (org_id, youth_member_id, branch_id, kind, year_no, criteria, submission, status,
                            submitted_by, reviewed_by, reviewed_at, decision, version)
    SELECT :org, y.id, :branch, item.kind, EXTRACT(YEAR FROM :'workshop_date'::date), item.criteria, item.submission,
           item.status, :actor, CASE WHEN item.status <> 'PENDING' THEN :actor END,
           CASE WHEN item.status <> 'PENDING' THEN CURRENT_TIMESTAMP END,
           CASE WHEN item.status <> 'PENDING' THEN '现场记录和服务反馈齐备。' END,
           CASE WHEN item.status <> 'PENDING' THEN 1 ELSE 0 END
    FROM youth_member y JOIN member m ON m.org_id = y.org_id AND m.id = y.member_id AND m.deleted = 0
    JOIN (VALUES ('20260005', 'EVALUATION', 'ARCHIVED', '活动参与与志愿服务', '提交团课学习总结和志愿服务签到情况。'),
                 ('20260006', 'EVALUATION', 'PENDING', '活动参与与小组协作', '提交小组分工记录和个人小结。'),
                 ('20260007', 'RECOMMENDATION', 'APPROVED', '支部评议与志愿实践', '团支部完成综合评议，附志愿服务总结。'),
                 ('20260008', 'RECOMMENDATION', 'PENDING', '团课参与及志愿实践', '提交团课记录，待支委会核对。'))
         AS item(student_no, kind, status, criteria, submission) ON item.student_no = m.student_no
    WHERE y.org_id = :org AND y.branch_id = :branch
    ON CONFLICT (org_id, youth_member_id, kind, year_no) DO NOTHING
    RETURNING id, status, submission, decision
)
INSERT INTO youth_case_event (org_id, case_id, action, note, actor_id)
SELECT :org, id, 'SUBMITTED', submission, :actor FROM added
UNION ALL SELECT :org, id, 'APPROVED', decision, :actor FROM added WHERE status IN ('APPROVED', 'ARCHIVED')
UNION ALL SELECT :org, id, 'ARCHIVED', NULL, :actor FROM added WHERE status = 'ARCHIVED';

INSERT INTO volunteer_activity (org_id, activity_id, max_minutes)
VALUES (:org, :volunteer_activity_id, 180), (:org, :workshop, 120)
ON CONFLICT (org_id, activity_id) DO NOTHING;

INSERT INTO volunteer_record (org_id, volunteer_activity_id, member_id, student_no, signin_id, signin_at,
                              service_minutes, status, submitted_by, submitted_at, reviewed_by, reviewed_at, decision, version)
SELECT :org, v.id, m.id, m.student_no, s.id, s.sign_time,
       CASE WHEN s.id IS NOT NULL THEN item.minutes END, CASE WHEN s.id IS NULL THEN 'REGISTERED' ELSE item.status END,
       CASE WHEN s.id IS NOT NULL AND item.minutes IS NOT NULL THEN :actor END,
       CASE WHEN s.id IS NOT NULL AND item.minutes IS NOT NULL THEN s.sign_time + INTERVAL '4 hours' END,
       CASE WHEN s.id IS NOT NULL AND item.status IN ('APPROVED', 'RETURNED') THEN :actor END,
       CASE WHEN s.id IS NOT NULL AND item.status IN ('APPROVED', 'RETURNED') THEN s.sign_time + INTERVAL '1 day' END,
       CASE WHEN s.id IS NOT NULL THEN item.decision END,
       CASE WHEN s.id IS NULL OR item.status = 'REGISTERED' THEN 0 WHEN item.status = 'PENDING' THEN 1 ELSE 2 END
FROM volunteer_activity v
JOIN (VALUES (:volunteer_activity_id, '20260005', 'APPROVED', 120, '现场签到与服务记录已核对。'),
             (:volunteer_activity_id, '20260006', 'PENDING', 90, NULL),
             (:volunteer_activity_id, '20260007', 'RETURNED', 150, '请补充服务结束时间。'),
             (:volunteer_activity_id, '20260008', 'REGISTERED', NULL, NULL),
             (:workshop, '20260009', 'REGISTERED', NULL, NULL), (:workshop, '20260010', 'REGISTERED', NULL, NULL))
     AS item(activity_id, student_no, status, minutes, decision) ON item.activity_id = v.activity_id
JOIN member m ON m.org_id = v.org_id AND m.student_no = item.student_no AND m.deleted = 0
JOIN member_session ms ON ms.org_id = m.org_id AND ms.id = m.session_id AND ms.is_current = 1 AND ms.deleted = 0
LEFT JOIN LATERAL (SELECT id, sign_time FROM signin s WHERE s.org_id = v.org_id AND s.activity_id = v.activity_id
                   AND s.student_no = m.student_no AND s.sign_time IS NOT NULL ORDER BY s.id LIMIT 1) s ON true
WHERE v.org_id = :org
ON CONFLICT DO NOTHING;

-- Save examples as user-owned history. This does not queue jobs or invoke external models.
WITH added AS (
    INSERT INTO agent_conversation (org_id, user_id, title)
    SELECT :org, :actor, example.title
    FROM (VALUES ('演示｜本周活动和分工'), ('演示｜活动收尾怎么整理')) AS example(title)
    WHERE NOT EXISTS (SELECT 1 FROM agent_conversation c WHERE c.org_id = :org AND c.user_id = :actor AND c.title = example.title)
    RETURNING id, title
)
INSERT INTO agent_message (org_id, conversation_id, role, content, mode, provider)
SELECT :org, a.id, m.role, m.content, m.mode, CASE WHEN m.role = 'assistant' THEN 'stub' END
FROM added a JOIN (VALUES
    ('演示｜本周活动和分工', 1, 'user', '这周有什么活动？我现在该跟进哪件事？', 'readonly'),
    ('演示｜本周活动和分工', 2, 'assistant', '本周有「校园协作主题团日」。可以先在活动任务中确认两个志愿服务主题，再核对团日场务与档案室值班。', 'readonly'),
    ('演示｜活动收尾怎么整理', 1, 'user', '活动结束后，哪些材料需要归档？', 'kb'),
    ('演示｜活动收尾怎么整理', 2, 'assistant', '请整理签到记录、活动总结和会议纪要。按《活动组织工作指引》，活动结束后五个工作日内提交总结。', 'kb'))
     AS m(title, step, role, content, mode) ON m.title = a.title ORDER BY a.id, m.step;

INSERT INTO agent_benchmark (org_id, batch_id, task_code, task_text, arm, mode, status, steps, agents, tool_calls, duration_ms)
SELECT :org, 'demo-page-coverage', 'T1_QUERY', '演示样本｜汇总最近活动的进度（虚构数据）',
       item.arm, item.mode, 'SUCCESS', item.steps, item.agents, item.calls, item.duration
FROM (VALUES ('SINGLE', 'SINGLE', 1, 1, 2, 920), ('MULTI', 'P2', 2, 2, 3, 1180))
     AS item(arm, mode, steps, agents, calls, duration)
WHERE NOT EXISTS (SELECT 1 FROM agent_benchmark WHERE org_id = :org AND batch_id = 'demo-page-coverage');

-- Populate the inbox without creating undelivered work in the notification pipeline.
WITH added AS (
    INSERT INTO notification (org_id, type, title, content, entity_type, entity_id, activity_id,
                              sender_id, recipient_id, event_key)
    VALUES (:org, 'TASK_ASSIGNED', '演示｜请核对团日场务安排', '团日场务已发布，可从我的排班查看时间和地点。',
            'ACTIVITY', :workshop, :workshop, :actor, :actor, 'demo-coverage-workshop-schedule'),
           (:org, 'PLAN_APPROVED', '演示｜竞赛筹备事项', '请查看党建知识竞赛的活动流程和当日分工。',
            'ACTIVITY', :contest_id, :contest_id, :actor, :actor, 'demo-coverage-contest-plan')
    ON CONFLICT (org_id, event_key) DO NOTHING RETURNING id, recipient_id, created_at
)
INSERT INTO notification_inbox (org_id, message_id, user_id, created_at)
SELECT :org, id, recipient_id, created_at FROM added;

\if :{?demo_seed_transaction}
\else
COMMIT;
\endif
