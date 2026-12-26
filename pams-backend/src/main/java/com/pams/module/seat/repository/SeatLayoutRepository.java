package com.pams.module.seat.repository;

import com.pams.module.seat.entity.SeatLayout;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SeatLayoutRepository extends JpaRepository<SeatLayout, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<SeatLayout> findByIdAndOrgIdAndIsTemplate(Long id, Long orgId, Integer isTemplate);

    Optional<SeatLayout> findTopByActivityIdOrderByUpdatedAtDesc(Long activityId);
    List<SeatLayout> findByActivityIdOrderByUpdatedAtDesc(Long activityId);
    List<SeatLayout> findByIsTemplateOrderByIdAsc(Integer isTemplate);
}
