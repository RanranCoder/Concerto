package com.pams.module.activity.entity;
import com.pams.common.OrgScoped;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "activity")
@SQLRestriction("deleted = 0")
public class Activity implements OrgScoped {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Version
    private Long revision = 0L;
    private String name;
    private String theme;
    private String type;
    @Enumerated(EnumType.STRING)
    private ActivityStatus status;
    private LocalDate startDate;
    private LocalDate endDate;
    private String location;
    private String organizer;
    private String targetAudience;
    private String host;
    private String leader;
    @Column(columnDefinition = "TEXT")
    private String description;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer deleted;
    @org.hibernate.annotations.TenantId
    private Long orgId;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String checkinToken;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private LocalDateTime checkinExpiresAt;
    @Enumerated(EnumType.STRING)
    private Signin.ScanMode checkinMode;
    private Boolean planRequired;
    private Long effectivePlanId;
    private LocalDateTime cancelledAt;
    private String cancelReason;
    private Boolean executionStarted;
}
