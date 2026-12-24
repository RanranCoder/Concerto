package com.pams.module.activity.repository;

import com.pams.module.activity.entity.ActivityPlan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ActivityPlanRepository extends JpaRepository<ActivityPlan, Long> {
    @Query("select p.activityId from ActivityPlan p where p.id=:id")
    Optional<Long> activityIdOf(@Param("id") Long id);

    List<ActivityPlan> findByDocumentFileId(Long documentFileId);
    // Native plans use these columns for search and can only link their saved DOCX.
    @Query("""
            SELECT p FROM ActivityPlan p WHERE p.documentFileId IS NULL AND (
                p.background LIKE :reference ESCAPE '!' OR p.purpose LIKE :reference ESCAPE '!'
                OR p.content LIKE :reference ESCAPE '!' OR p.flow LIKE :reference ESCAPE '!'
                OR p.notice LIKE :reference ESCAPE '!' OR p.emergency LIKE :reference ESCAPE '!'
                OR p.budget LIKE :reference ESCAPE '!' OR p.sectionOrder LIKE :reference ESCAPE '!'
            )
            """)
    List<ActivityPlan> legacyPlansReferencingFile(@Param("reference") String reference);
    /** B5 fix: 替代 findAll() 全表扫描 */
    Optional<ActivityPlan> findTopByActivityIdOrderByVersionDesc(Long activityId);

    /** B5 fix: 按版本倒序查询 */
    List<ActivityPlan> findByActivityIdOrderByVersionDesc(Long activityId);
}
