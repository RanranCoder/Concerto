-- Only load into a disposable, empty-seed V86 database. Never use production samples.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path=pams;
DO $$
BEGIN
 IF current_database() NOT LIKE 'pams_acceptance_%' OR EXISTS(SELECT 1 FROM member) THEN
  RAISE EXCEPTION 'requires isolated empty acceptance database';
 END IF;
END $$;
INSERT INTO organization(id,name) VALUES (901,'合成甲'),(902,'合成乙');
INSERT INTO member_session(id,name,org_id) VALUES(901,'第一届',901),(902,'第一届',902),(903,'第二届',901);
INSERT INTO member(id,session_id,org_id,name,student_no,position,status) VALUES
(901,901,901,'同名','A01','STAFF','ALUMNI'),(902,901,901,'同名','A02','STAFF','ACTIVE'),
(903,902,902,'同名','A01','STAFF','ACTIVE'),(904,903,901,'同名','A01','STAFF','ACTIVE'),(905,903,901,'待开户','A03','STAFF','ACTIVE');
INSERT INTO sys_role(id,code,name,org_id) VALUES (901,'TEST901','测试',901),(902,'TEST902','测试',902);
INSERT INTO sys_user(id,org_id,role_id,username,password,real_name,student_no,status,deleted) VALUES
(901,901,901,'fixture901','!','同名','A01',1,0),(902,902,902,'fixture902','!','同名','A01',0,0),
(903,901,901,'fixture903','!','同名','A02',1,0);
INSERT INTO activity(id,name,org_id,status,deleted,created_by) VALUES (901,'归档',901,'ARCHIVED',0,901);
INSERT INTO task(activity_id,name,org_id,status,deleted) VALUES(901,'遗留',901,'TODO',0);
INSERT INTO schedule(activity_id,org_id,schedule_type,status,schedule_date,start_time,end_time)
 VALUES(901,901,'ACTIVITY','PUBLISHED',CURRENT_DATE+1,'08:00','09:00');
INSERT INTO credit_record(org_id,person_name,student_no,credit,project,activity_id)
 VALUES(901,'同名','A01',1,'历史',901),(902,'同名','A01',2,'历史',NULL);
INSERT INTO party_member(org_id,id,name,deleted) VALUES(901,901,'合成',0);
INSERT INTO party_stage(org_id,member_id,stage,status) VALUES(901,901,'APPLICANT','CURRENT'),(901,901,'ACTIVE','CURRENT');
COMMIT;
