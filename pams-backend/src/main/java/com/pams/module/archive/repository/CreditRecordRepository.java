package com.pams.module.archive.repository;

import com.pams.module.archive.entity.CreditRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface CreditRecordRepository extends JpaRepository<CreditRecord, Long>,
        JpaSpecificationExecutor<CreditRecord> {
    List<CreditRecord> findBySourceActivityId(Long sourceActivityId);
    List<CreditRecord> findByBatchId(String batchId);
    List<CreditRecord> findByStudentNoOrderByCreatedAtDesc(String studentNo);

    @org.springframework.data.jpa.repository.Query(value = """
        SELECT c.* FROM credit_record c JOIN member_account_link l ON c.org_id=l.org_id AND c.user_id=l.user_id
        WHERE l.org_id=?1 AND l.source NOT LIKE 'void:%' AND l.member_id=?2 AND l.session_id=?3 AND c.entry_status='ACTIVE'
          AND c.created_at>=l.valid_from AND (l.valid_to IS NULL OR c.created_at<l.valid_to)
        ORDER BY c.created_at DESC
        """,nativeQuery=true)
    List<CreditRecord> termCredits(Long org, Long member, Long session);
}
