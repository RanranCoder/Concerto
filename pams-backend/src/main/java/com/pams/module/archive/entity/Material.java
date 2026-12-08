package com.pams.module.archive.entity;
import com.pams.common.OrgScoped;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "material")
@SQLRestriction("deleted = 0")
public class Material implements OrgScoped {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 150)
    private String name;
    @Column(nullable = false, length = 30)
    private String bizType;
    private Long activityId;
    private Long deptId;
    private Long uploaderId;
    @Column(length = 200)
    private String tag;
    @Column(length = 500)
    private String description;
    private Long fileId;
    @JsonIgnore
    @Column(updatable = false)
    private Long createFileId;
    @JsonIgnore
    @Column(length = 36, updatable = false)
    private String createRequestId;
    @JsonIgnore
    @Column(length = 64, updatable = false)
    private String createRequestHash;
    private LocalDateTime createdAt;
    private Integer deleted;
    @org.hibernate.annotations.TenantId
    private Long orgId;
}
