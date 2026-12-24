package com.pams.module.activity.entity;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pams.common.OrgScoped;
import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "signin")
public class Signin implements OrgScoped {
    public enum SignType { MANUAL, SCAN, SELF }
    public enum ScanMode { ACCOUNT, GUEST }
    public enum ScanVerification { ACCOUNT, SELF_REPORTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long activityId;
    private Long sessionId;
    private String purpose;
    private String evidenceStatus = "VALID";
    @Version
    private Long revision = 0L;

    @PrePersist
    void inferPurpose() {
        if (purpose == null) purpose = scheduleId == null ? "ATTEND" : "SHIFT";
    }
    private Long scheduleId;
    private Long personId;
    private String name;
    private String studentNo;
    private String className;
    private String identityType;
    @Enumerated(EnumType.STRING)
    private SignType signType;
    @Enumerated(EnumType.STRING)
    private ScanVerification scanVerification;
    @JsonIgnore
    private String scanIdentityKey;
    private LocalDateTime signTime;
    private String location;
    private String phone;
    private String remark;
    /** 扫码提交的自定义表单字段值（JSON：字段名->值），供签到记录回显 */
    @Column(columnDefinition = "TEXT")
    private String fieldsJson;
    private LocalDateTime createdAt;
    @org.hibernate.annotations.TenantId
    private Long orgId;

    @JsonIgnore
    public boolean isSelfReported() {
        return scanVerification == ScanVerification.SELF_REPORTED
                || (scanVerification == null && signType == SignType.SCAN && personId == null);
    }
}
