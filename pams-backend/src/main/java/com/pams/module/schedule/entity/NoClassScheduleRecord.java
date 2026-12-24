package com.pams.module.schedule.entity;
import com.pams.common.OrgScoped;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

/** 批量导入生成的无课表（按部门+学期只保留最新一份）。gridJson 为 NoClassScheduleRowVO 列表的 JSON。 */
@Data
@Entity
@Table(name = "no_class_schedule")
public class NoClassScheduleRecord implements OrgScoped {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long deptId;
    private Long batchId;
    private String deptName;
    @Column(nullable = false, length = 20)
    private String semester;
    @Column(nullable = false, columnDefinition = "MEDIUMTEXT")
    private String gridJson;
    private LocalDateTime createdAt;
    @org.hibernate.annotations.TenantId
    private Long orgId;
}
