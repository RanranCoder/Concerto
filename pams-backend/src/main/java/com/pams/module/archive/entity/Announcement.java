package com.pams.module.archive.entity;
import com.pams.common.OrgScoped;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "announcement")
@SQLRestriction("deleted = 0")
public class Announcement implements OrgScoped {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long activityId;
    @Column(nullable = false, length = 150)
    private String title;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;
    private Long publisherId;
    private LocalDateTime publishTime;
    private LocalDateTime createdAt;
    private Integer deleted;
    private boolean important;
    private boolean requireConfirmation;
    private int confirmationVersion = 1;
    @org.hibernate.annotations.TenantId
    private Long orgId;
}
