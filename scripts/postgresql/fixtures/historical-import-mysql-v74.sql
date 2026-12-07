-- Synthetic data for a disposable MySQL Flyway V74 database.
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';
START TRANSACTION;

INSERT INTO organization (id, name, type, enabled_packs) VALUES
    (5101, '导入验收甲', 'OTHER', JSON_OBJECT('core', TRUE, 'tags', JSON_ARRAY('甲', '乙'))),
    (5102, '导入验收乙', 'OTHER', JSON_OBJECT());

INSERT INTO sys_role (id, org_id, code, name, level, data_scope) VALUES
    (5101, 5101, 'IMPORT_TEST', '验收角色', 1, 'ALL'),
    (5102, 5102, 'IMPORT_TEST', '验收角色', 1, 'ALL');

INSERT INTO sys_user (id, org_id, username, password, real_name, role_id, status) VALUES
    (5101, 5101, 'import-fixture-a', 'disabled', '合成账号甲', 5101, 0),
    (5102, 5102, 'import-fixture-b', 'disabled', '合成账号乙', 5102, 0);

INSERT INTO activity (id, org_id, name, start_date, status) VALUES
    (5101, 5101, '历史活动甲', '2026-10-31', 'EXECUTING'),
    (5102, 5102, '历史活动乙', '2026-11-01', 'FINISHED');

INSERT INTO schedule (id, org_id, activity_id, schedule_type, schedule_date, start_time, end_time, status) VALUES
    (5101, 5101, 5101, 'ACTIVITY', '2026-10-31', '09:00:00', '10:30:00', 'ENDED'),
    (5102, 5102, 5102, 'ACTIVITY', '2026-11-01', '13:30:00', '14:30:00', 'ENDED');

INSERT INTO schedule_person (id, org_id, schedule_id, user_id, person_name) VALUES
    (5101, 5101, 5101, 5101, '合成账号甲'),
    (5102, 5102, 5102, 5102, '合成账号乙');

INSERT INTO attendance (id, org_id, schedule_id, person_id, person_name, status, status_source) VALUES
    (5101, 5101, 5101, 5101, '合成账号甲', 'NORMAL', 'AUTO'),
    (5102, 5102, 5102, 5102, '合成账号乙', 'LEAVE', 'MANUAL');

INSERT INTO attendance_audit (id, org_id, attendance_id, old_status, new_status) VALUES
    (5102, 5102, 5102, 'PENDING', 'LEAVE');

INSERT INTO signin (id, org_id, activity_id, schedule_id, person_id, name, sign_type, sign_time, fields_json) VALUES
    (5101, 5101, 5101, 5101, 5101, '合成账号甲', 'SCAN', '2026-10-31 09:00:00', '{"核验号":"001"}');

INSERT INTO task (id, org_id, activity_id, name) VALUES
    (5101, 5101, 5101, '依赖任务'),
    (5102, 5101, 5101, '在后创建的前置任务');
UPDATE task SET depends_on = 5102 WHERE id = 5101;

COMMIT;
ALTER TABLE activity AUTO_INCREMENT = 6000;
ALTER TABLE template_asset AUTO_INCREMENT = 7000;
