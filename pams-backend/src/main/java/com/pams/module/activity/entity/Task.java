package com.pams.module.activity.entity;
import com.pams.common.OrgScoped;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "task")
@SQLRestriction("deleted = 0")
public class Task implements OrgScoped {
    public enum TaskStatus { TODO, DOING, DONE, DELAYED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Version
    private Long revision;
    private Long activityId;
    private String name;
    private Long deptId;
    private String assignee;
    private Long assigneeUserId;
    private LocalDate startDate;
    private LocalDate endDate;
    private Long dependsOn;
    private Integer isMilestone;
    private Integer progress;
    @Enumerated(EnumType.STRING)
    private TaskStatus status;
    private Integer priority;
    @Column(columnDefinition = "TEXT")
    private String description;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer deleted;
    @org.hibernate.annotations.TenantId
    private Long orgId;
    private Boolean requiredForClosure;
    private Boolean requiresAcceptance;
    private String acceptanceState;
    private LocalDateTime terminatedAt;
    private String terminationReason;
    private Long terminatedBy;
}
