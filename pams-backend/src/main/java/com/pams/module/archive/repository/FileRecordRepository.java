package com.pams.module.archive.repository;

import com.pams.module.archive.entity.FileRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FileRecordRepository extends JpaRepository<FileRecord, Long> {
    java.util.Optional<FileRecord> findFirstByPath(String path);

    List<FileRecord> findAllByIdIn(Collection<Long> ids);
    Optional<FileRecord> findByOrgIdAndUploaderIdAndUploadRequestId(Long orgId, Long uploaderId, String requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<FileRecord> findByIdAndOrgId(Long id, Long orgId);
}
