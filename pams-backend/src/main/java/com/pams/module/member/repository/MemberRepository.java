package com.pams.module.member.repository;

import com.pams.module.member.entity.Member;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface MemberRepository extends JpaRepository<Member, Long>, JpaSpecificationExecutor<Member> {
    List<Member> findBySessionId(Long sessionId);
    boolean existsBySessionIdAndStudentNo(Long sessionId, String studentNo);
    boolean existsBySessionIdAndStudentNoAndIdNot(Long sessionId, String studentNo, Long id);
    long countBySessionId(Long sessionId);

    @Modifying
    @Transactional
    @Query("update Member m set m.status = 'ALUMNI', m.updatedAt = :now " +
           "where m.sessionId = :sessionId and m.status = 'ACTIVE' and m.deleted = 0")
    int archiveSession(@Param("sessionId") Long sessionId, @Param("now") LocalDateTime now);

    @Modifying
    @Query(value="""
        UPDATE member_account_link SET valid_to=?3,updated_at=?3,revision=revision+1
        WHERE org_id=?1 AND session_id=?2 AND valid_to IS NULL
        """,nativeQuery=true)
    int closeSessionLinks(Long org, Long session, LocalDateTime now);

    @Query(value="SELECT count(*) FROM member_account_link WHERE org_id=?1 AND source NOT LIKE 'void:%' AND member_id=?2",nativeQuery=true)
    long linkCount(Long org, Long member);

    interface TermHistory {
        Long getScheduleCount();
        Long getAttendanceCount();
    }

    @org.springframework.data.jpa.repository.Query(value = """
        SELECT count(DISTINCT p.schedule_id) AS "scheduleCount",count(DISTINCT a.id) AS "attendanceCount"
        FROM member_account_link l
        LEFT JOIN schedule s ON s.org_id=l.org_id AND s.schedule_date+s.start_time>=l.valid_from
          AND (l.valid_to IS NULL OR s.schedule_date+s.start_time<l.valid_to) AND s.status<>'CANCELLED'
        LEFT JOIN schedule_person p ON p.org_id=l.org_id AND p.user_id=l.user_id AND p.schedule_id=s.id
        LEFT JOIN attendance a ON a.org_id=l.org_id AND a.person_id=l.user_id AND a.schedule_id=s.id
        WHERE l.org_id=?1 AND l.source NOT LIKE 'void:%' AND l.member_id=?2 AND l.session_id=?3 GROUP BY l.member_id
        """, nativeQuery=true)
    java.util.Optional<TermHistory> history(Long org, Long member, Long session);
}
