package com.pams.module.archive.repository;

import com.pams.module.archive.entity.Material;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Set;
import java.util.List;
import java.util.Optional;

public interface MaterialRepository extends JpaRepository<Material, Long>,
        JpaSpecificationExecutor<Material> {

    /**
     * 最近 5 条材料（createdAt 倒序）。
     * 替代 findAll 全表遍历后内存排序/截断。
     * DESC 默认 NULLS LAST，与原 nullsLast(reverseOrder()) 一致。
     * @SQLRestriction(deleted=0) 自动生效。
     */
    List<Material> findTop5ByOrderByCreatedAtDesc();

    // Retain protection for historical soft-deleted relationships. Native SQL must scope the tenant explicitly.
    @Query(value = """
            select exists(select 1 from material
              where org_id = :org and file_id = :file and upper(trim(biz_type)) in (:types))
            """, nativeQuery = true)
    boolean hasSensitiveFileReference(@Param("org") Long orgId, @Param("file") Long fileId,
                                      @Param("types") Set<String> types);

    @Query(value = """
            select id, create_request_hash as "requestHash" from material
            where org_id = :org and uploader_id = :uploader and create_file_id = :file
              and create_request_id = :requestId
            """, nativeQuery = true)
    Optional<CreateReceipt> findCreateReceipt(@Param("org") Long orgId, @Param("uploader") Long uploaderId,
                                              @Param("file") Long fileId, @Param("requestId") String requestId);

    interface CreateReceipt {
        Long getId();
        String getRequestHash();
    }
}
