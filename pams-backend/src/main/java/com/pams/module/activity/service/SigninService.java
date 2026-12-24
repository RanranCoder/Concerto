package com.pams.module.activity.service;

import com.pams.common.BusinessTime;
import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.activity.entity.Activity;
import com.pams.module.activity.dto.SigninRequest;
import com.pams.module.activity.dto.SigninSummaryVO;
import com.pams.module.activity.dto.SigninTokenDTO;
import com.pams.module.activity.entity.Signin;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.activity.repository.SigninRepository;
import com.pams.module.notification.event.SigninCompletedEvent;
import com.pams.module.routine.entity.Attendance;
import com.pams.module.routine.entity.Schedule;
import com.pams.module.routine.entity.SchedulePerson;
import com.pams.module.routine.repository.AttendanceRepository;
import com.pams.module.routine.service.AttendanceWindow;
import com.pams.module.routine.repository.SchedulePersonRepository;
import com.pams.module.routine.repository.ScheduleRepository;
import com.pams.repository.UserRepository;
import com.pams.security.LoginUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Activity QR tokens and sign-in records. A scheduled sign-in belongs to one roster and time window. */
@Service
public class SigninService {
    private final SigninRepository repository;
    private final ActivityRepository activityRepository;
    private final SigninRosterService rosterService;
    private final ApplicationEventPublisher eventPublisher;
    private final Map<String, TokenEntry> tokenStore = new ConcurrentHashMap<>();
    /** 访客到场与正式名单分别完成。该去重仍为进程内状态。 */
    private record Completion(Long activityId, boolean formal) {}
    private final Set<Completion> completedNotified = ConcurrentHashMap.newKeySet();
    @Autowired(required = false)
    private com.pams.security.SigninRateLimiter scanLimiter;

    private ScheduleRepository scheduleRepository;
    private SchedulePersonRepository schedulePersonRepository;
    private AttendanceRepository attendanceRepository;
    private UserRepository userRepository;
    @Autowired(required = false)
    private com.pams.module.routine.service.AttendanceManageService attendanceManagement;
    @Autowired(required=false)
    private org.springframework.jdbc.core.JdbcTemplate tenantJdbc;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public SigninService(SigninRepository repository, ActivityRepository activityRepository,
                         SigninRosterService rosterService) {
        this(repository, activityRepository, rosterService, null);
    }

    @Autowired
    public SigninService(SigninRepository repository, ActivityRepository activityRepository,
                         SigninRosterService rosterService, ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.activityRepository = activityRepository;
        this.rosterService = rosterService;
        this.eventPublisher = eventPublisher;
    }

    @Autowired
    public void setAttendanceDeps(ScheduleRepository scheduleRepository,
                                  SchedulePersonRepository schedulePersonRepository,
                                  AttendanceRepository attendanceRepository,
                                  UserRepository userRepository) {
        this.scheduleRepository = scheduleRepository;
        this.schedulePersonRepository = schedulePersonRepository;
        this.attendanceRepository = attendanceRepository;
        this.userRepository = userRepository;
    }

    public static class TokenEntry {
        private final Long activityId;
        private final Long orgId;
        private final LocalDateTime expiresAt;
        private final Signin.ScanMode mode;
        public TokenEntry(Long activityId, LocalDateTime expiresAt) {
            this(activityId, expiresAt, OrgContext.getOrDefault(), Signin.ScanMode.GUEST);
        }
        public TokenEntry(Long activityId, LocalDateTime expiresAt, Long orgId, Signin.ScanMode mode) {
            this.activityId = activityId;
            this.expiresAt = expiresAt;
            this.orgId = orgId;
            this.mode = mode;
        }
        public Long getOrgId() { return orgId; }
        public Long getActivityId() { return activityId; }
        public LocalDateTime getExpiresAt() { return expiresAt; }
    }

    /** 生成活动唯一签到令牌（24h 有效）；刷新即作废该活动旧令牌（新码生效、旧码作废） */
    @Transactional
    public SigninTokenDTO generateToken(Long activityId) {
        return generateToken(activityId, null);
    }

    @Transactional
    public SigninTokenDTO generateToken(Long activityId, Signin.ScanMode requested) {
        String token = UUID.randomUUID().toString().replace("-", "");
        LocalDateTime expiresAt = AttendanceWindow.now().plusHours(24).withNano(0);
        Signin.ScanMode mode;
        if (tenantJdbc == null) {
            mode = requested == null ? Signin.ScanMode.GUEST : requested;
            tokenStore.entrySet().removeIf(e -> e.getValue().getActivityId().equals(activityId));
            tokenStore.put(token, new TokenEntry(activityId, expiresAt, OrgContext.getOrDefault(), mode));
        } else {
            var activity = activityRepository.lockById(activityId)
                    .filter(a -> a.getCancelledAt()==null && a.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                    .orElseThrow(() -> new BizException(2001, "活动不存在"));
            boolean scheduled = !activitySchedules(activityId).isEmpty();
            mode = requested != null ? requested : scheduled ? Signin.ScanMode.ACCOUNT
                    : activity.getCheckinMode() != null ? activity.getCheckinMode()
                    : activity.getCheckinToken() != null ? Signin.ScanMode.GUEST : Signin.ScanMode.ACCOUNT;
            activity.setCheckinToken(token);
            activity.setCheckinExpiresAt(expiresAt);
            activity.setCheckinMode(mode);
            activityRepository.saveAndFlush(activity);
        }
        SigninTokenDTO dto = new SigninTokenDTO();
        dto.setToken(token);
        dto.setActivityId(activityId);
        dto.setExpiresAt(expiresAt);
        dto.setScanMode(mode);
        return dto;
    }

    /** 关闭签到：使该活动当前码立即失效（后续自动考勤照常判缺席），重开即重新生成新码 */
    @Transactional
    public void revokeToken(Long activityId) {
        if (tenantJdbc == null) {
            tokenStore.entrySet().removeIf(e -> e.getValue().getActivityId().equals(activityId));
            return;
        }
        var activity = activityRepository.lockById(activityId)
                .orElseThrow(() -> new BizException(2001, "活动不存在"));
        activity.setCheckinToken(null);
        activity.setCheckinExpiresAt(null);
        activityRepository.save(activity);
    }

    public SigninTokenDTO currentToken(Long activityId) {
        var activity = activityRepository.findById(activityId)
                .filter(a -> com.pams.common.OrgContext.getOrDefault().equals(a.getOrgId()))
                .orElseThrow(() -> new BizException(2001, "活动不存在"));
        if (activity.getCheckinToken() == null || activity.getCheckinExpiresAt() == null
                || !AttendanceWindow.now().isBefore(activity.getCheckinExpiresAt())) return null;
        var dto = new SigninTokenDTO();
        dto.setActivityId(activityId);
        dto.setToken(activity.getCheckinToken());
        dto.setExpiresAt(activity.getCheckinExpiresAt());
        dto.setScanMode(effectiveMode(activity.getCheckinMode(), !activitySchedules(activityId).isEmpty()));
        return dto;
    }

    /** 测试辅助：将 token 置为已过期 */
    public void forceExpire(String token) {
        TokenEntry e = tokenStore.get(token);
        if (e != null) {
            tokenStore.put(token, new TokenEntry(e.getActivityId(), BusinessTime.now().minusSeconds(1), e.getOrgId(), e.mode));
        }
    }

    @Transactional
    public Signin scanSignin(String token, String name, String studentNo) {
        return scanSignin(token, name, studentNo, null);
    }

    @Transactional
    public Signin scanSignin(String token, String name, String studentNo, Map<String, String> fields) {
        return scanSignin(token, name, studentNo, fields, null);
    }

    @Transactional
    public Signin scanSignin(String token, String name, String studentNo, Map<String, String> fields, LoginUser current) {
        return scanSignin(token,name,studentNo,fields,current,null,null);
    }

    public List<Map<String,Object>> openShifts(Long activityId) {
        var now = AttendanceWindow.now();
        return activitySchedules(activityId).stream().filter(slot -> AttendanceWindow.isOpen(slot,now))
                .map(slot -> Map.<String,Object>of("id",slot.getId(),"date",slot.getScheduleDate(),
                        "start",slot.getStartTime(),"end",slot.getEndTime())).toList();
    }

    @Transactional
    public Signin scanSignin(String token, String name, String studentNo, Map<String,String> fields,
                             LoginUser current, String purpose, Long scheduleId) {
        if (purpose != null && !"SHIFT".equals(purpose) && !"ATTEND".equals(purpose)
                || scheduleId != null && !"SHIFT".equals(purpose))
            throw new BizException(400,"签到用途与班次不匹配");
        TokenEntry entry = resolveTokenEntry(token);
        Long activityId = entry.getActivityId();
        Signin.ScanMode configuredMode = entry.mode;
        if (tenantJdbc == null) {
            if (!activityRepository.existsById(activityId)) throw new BizException(2001, "活动不存在");
        } else {
            Activity activity = activityRepository.lockById(activityId)
                    .filter(row -> row.getCancelledAt()==null && row.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                    .filter(row -> Objects.equals(row.getOrgId(), entry.getOrgId()))
                    .orElseThrow(() -> new BizException(2001, "活动不存在"));
            if (!token.equals(activity.getCheckinToken())) throw new BizException(2302, "签到码无效或已失效");
            if (activity.getCheckinExpiresAt() == null || !AttendanceWindow.now().isBefore(activity.getCheckinExpiresAt()))
                throw new BizException(2303, "签到码已过期，请刷新");
            configuredMode = activity.getCheckinMode();
        }
        List<Schedule> schedules = activitySchedules(activityId);
        boolean formal = effectiveMode(configuredMode, !schedules.isEmpty()) == Signin.ScanMode.ACCOUNT;
        LocalDateTime st = AttendanceWindow.now();
        boolean shift = "SHIFT".equals(purpose) || purpose == null && formal && schedules.stream()
                .anyMatch(slot -> Schedule.STATUS_PUBLISHED.equals(slot.getStatus())
                        && slot.getScheduleDate()!=null && slot.getEndTime()!=null
                        && st.isBefore(slot.getScheduleDate().atTime(slot.getEndTime())));
        if (shift && !formal) throw new BizException(403,"访客不能核销班次");
        Signin s = new Signin();
        s.setPurpose(shift ? "SHIFT" : "ATTEND");
        if (formal) {
            long orgId = OrgContext.getOrDefault();
            if (current == null || !Objects.equals(current.getOrgId(), orgId))
                throw new BizException(2307, "请登录活动所属组织的账号后签到");
            var account = userRepository.findById(current.getId())
                    .filter(u -> Objects.equals(u.getOrgId(), orgId)
                            && Integer.valueOf(1).equals(u.getStatus())
                            && !Long.valueOf(1).equals(u.getDeleted()))
                    .orElseThrow(() -> new BizException(2307, "请登录活动所属组织的账号后签到"));
            s.setPersonId(account.getId());
            name = account.getRealName() == null ? null : account.getRealName().trim();
            studentNo = account.getStudentNo();
        }
        name = SigninFields.normalized(name);
        if (name == null) throw new BizException(400, "签到码或姓名不能为空");
        if (name.length() > 50) throw new BizException(400, "姓名长度不能超过50个字符");
        s.setActivityId(activityId);
        var submission = SigninFields.apply(s, fields, name, studentNo);
        if (tooLong(s.getStudentNo(), 20) || tooLong(s.getPhone(), 20)
                || tooLong(s.getClassName(), 100) || tooLong(s.getIdentityType(), 30))
            throw new BizException(400, "学号、手机号、班级或身份超过长度限制");
        s.setScanVerification(formal ? Signin.ScanVerification.ACCOUNT : Signin.ScanVerification.SELF_REPORTED);
        String key = formal ? "account:" + s.getPersonId() : "guest:" + fingerprint(SigninFields.identity(submission));
        String subject = key;
        if (scanLimiter != null) scanLimiter.identity(activityId, key);
        s.setSignType(Signin.SignType.SCAN);
        s.setSignTime(st);
        s.setCreatedAt(BusinessTime.now());
        if (rosterService != null && rosterService.isInRoster(activityId, submission)) {
            s.setRemark("（应签名单）");
        }

        if (shift) {
            if (scheduleId != null) {
                schedules = schedules.stream().filter(slot -> scheduleId.equals(slot.getId())).toList();
                var retry = repository.findByActivityIdAndScanIdentityKey(activityId,"shift:"+scheduleId+":"+s.getPersonId());
                if (retry.isPresent()) return retry.get();
            }
            Signin previous = bindScan(s, st, schedules);
            if (previous != null) return previous;
            key = "shift:" + s.getScheduleId() + ":" + s.getPersonId();
        } else {
            var previous = repository.findByActivityIdAndScanIdentityKey(activityId, key);
            if (previous.isEmpty() && !formal)
                previous = repository.findByActivityIdAndScanIdentityKey(activityId,"guest:"+fingerprint(submission));
            if (previous.isPresent()) return previous.get();
        }
        s.setScanIdentityKey(key);
        if (tenantJdbc != null) tenantJdbc.update("""
                INSERT INTO activity_participant(org_id,activity_id,subject_key,user_id,verification,member_id)
                SELECT ?,?,?,?,?,(SELECT min(member_id) FROM member_account_link WHERE org_id=? AND user_id=?
                    AND valid_to IS NULL HAVING count(*)=1)
                WHERE NOT EXISTS (SELECT 1 FROM activity_participant WHERE org_id=? AND activity_id=? AND subject_key=?)
                """,OrgContext.getOrDefault(),activityId,subject,s.getPersonId(),s.getScanVerification().name(),
                OrgContext.getOrDefault(),s.getPersonId(),OrgContext.getOrDefault(),activityId,subject);

        Signin saved = repository.save(s);
        if (formal || !requiresVerifiedRosterEvidence(activityId)) maybeNotifyCompleted(activityId);
        return saved;
    }

    private static boolean tooLong(String value, int limit) {
        return value != null && value.length() > limit;
    }

    private static String fingerprint(Map<String, String> submission) {
        try {
            byte[] input = SigninFields.write(new TreeMap<>(submission)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record Assignment(Schedule schedule, SchedulePerson person) {}

    /** Returns the original receipt when the same account retries its QR sign-in. */
    private Signin bindScan(Signin signin, LocalDateTime now, List<Schedule> schedules) {
        List<Assignment> matches = assignments(schedules.stream().filter(s -> AttendanceWindow.isOpen(s, now)).toList(), signin);
        List<Assignment> started = matches.stream().filter(a ->
                !now.isBefore(a.schedule().getScheduleDate().atTime(a.schedule().getStartTime()))).toList();
        if (!started.isEmpty()) matches = started;
        if (matches.isEmpty()) throw new BizException(2306, "当前没有属于你的可签到班次，请核对排班时间");
        if (matches.size() > 1) throw new BizException(409, "同一时间有多个匹配班次，请联系排班负责人核对");
        Assignment assignment = matches.getFirst();
        Schedule slot = lockAssignment(assignment);
        var lockedAt = AttendanceWindow.now();
        signin.setSignTime(lockedAt);
        if (!AttendanceWindow.isOpen(slot, lockedAt)) throw new BizException(409, "班次已变更，请重新签到");
        Attendance existing = personOfAttendance(slot.getId(), assignment.person());
        if (existing != null && Attendance.isSigned(existing.getStatus())) {
            return repository.findFirstByActivityIdAndScheduleIdAndPersonIdAndSignTypeOrderByIdAsc(
                            signin.getActivityId(), slot.getId(), assignment.person().getUserId(), Signin.SignType.SCAN)
                    .orElseThrow(() -> new BizException(2305, "你已完成本班次签到"));
        }
        if (existing != null && (Attendance.SOURCE_MANUAL.equals(existing.getStatusSource())
                || !Attendance.STATUS_PENDING.equals(Attendance.normalizedStatus(existing.getStatus()))))
            throw new BizException(409, "本班次已有考勤结论，请联系管理员核对");
        applyAssignment(signin, slot, assignment.person(), existing, AttendanceWindow.status(slot, lockedAt), false);
        return null;
    }

    private List<Schedule> activitySchedules(Long activityId) {
        if (scheduleRepository == null) return List.of();
        return scheduleRepository.findByScheduleTypeAndActivityId(Schedule.TYPE_ACTIVITY, activityId).stream()
                .filter(s -> !Schedule.STATUS_DRAFT.equals(s.getStatus()) && !Schedule.STATUS_CANCELLED.equals(s.getStatus())).toList();
    }

    public boolean scanRequiresAccount(Long activityId) {
        var mode = activityRepository.findById(activityId).map(Activity::getCheckinMode).orElse(null);
        return effectiveMode(mode, !activitySchedules(activityId).isEmpty()) == Signin.ScanMode.ACCOUNT;
    }

    boolean requiresVerifiedRosterEvidence(Long activityId) {
        return !activitySchedules(activityId).isEmpty()
                || activityRepository.findById(activityId).map(Activity::getCheckinMode).orElse(null) == Signin.ScanMode.ACCOUNT;
    }

    private static Signin.ScanMode effectiveMode(Signin.ScanMode mode, boolean scheduled) {
        return mode != null ? mode : scheduled ? Signin.ScanMode.ACCOUNT : Signin.ScanMode.GUEST;
    }

    private List<Assignment> assignments(List<Schedule> schedules, Signin signin) {
        if (schedules.isEmpty()) return List.of();
        var people = schedulePersonRepository.findByScheduleIdIn(schedules.stream().map(Schedule::getId).toList());
        Long id = signin.getPersonId();
        if (id == null && signin.getStudentNo() != null && !signin.getStudentNo().isBlank() && userRepository != null) {
            Long orgId = com.pams.common.OrgContext.getOrDefault();
            var ids = userRepository.findByStudentNo(signin.getStudentNo()).stream()
                    .filter(u -> orgId.equals(u.getOrgId()) && Integer.valueOf(1).equals(u.getStatus())
                            && !Integer.valueOf(1).equals(u.getDeleted()))
                    .map(com.pams.entity.User::getId).distinct().toList();
            if (ids.size() != 1) return List.of();
            id = ids.getFirst();
        }
        if (id == null) {
            var ids = people.stream().filter(p -> signin.getName() != null && signin.getName().equalsIgnoreCase(p.getPersonName()))
                    .map(SchedulePerson::getUserId).filter(java.util.Objects::nonNull).distinct().toList();
            if (ids.size() != 1) return List.of();
            id = ids.getFirst();
        }
        Long userId = id;
        Map<Long, Schedule> byId = new HashMap<>();
        schedules.forEach(s -> byId.put(s.getId(), s));
        Map<Long, SchedulePerson> bySchedule = new java.util.LinkedHashMap<>();
        people.stream().filter(p -> userId.equals(p.getUserId())).forEach(p -> bySchedule.putIfAbsent(p.getScheduleId(), p));
        return bySchedule.values().stream().map(p -> new Assignment(byId.get(p.getScheduleId()), p)).toList();
    }

    private Schedule lockAssignment(Assignment assignment) {
        Schedule candidate = assignment.schedule();
        Schedule current = scheduleRepository.lockById(candidate.getId())
                .orElseThrow(() -> new BizException(409, "班次已变更，请刷新"));
        if (entityManager != null) entityManager.refresh(current, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        boolean stillAssigned = schedulePersonRepository.findCurrentRoster(current.getId()).stream()
                .anyMatch(p -> assignment.person().getUserId().equals(p.getUserId()));
        if (!stillAssigned) throw new BizException(409, "排班人员已变更，请刷新");
        return current;
    }

    /** Binds manual entries only when there is an unambiguous scheduled assignment. */
    private void bindManual(Signin signin) {
        List<Assignment> matches = assignments(activitySchedules(signin.getActivityId()).stream()
                .filter(s -> Schedule.STATUS_PUBLISHED.equals(s.getStatus()) || Schedule.STATUS_ENDED.equals(s.getStatus()))
                .toList(), signin);
        var time = signin.getSignTime();
        List<Assignment> timed = matches.stream().filter(a -> {
            Schedule s = a.schedule();
            return s.getScheduleDate() != null && s.getStartTime() != null && s.getEndTime() != null
                    && !time.isBefore(s.getScheduleDate().atTime(s.getStartTime()).minusMinutes(30))
                    && time.isBefore(s.getScheduleDate().atTime(s.getEndTime()));
        }).toList();
        if (!timed.isEmpty()) matches = timed;
        if (matches.isEmpty()) return;
        if (matches.size() != 1) throw new BizException(409, "该成员有多个班次，请指定实际签到时间或从考勤明细补签");
        Assignment assignment = matches.getFirst();
        Schedule slot = lockAssignment(assignment);
        if (!Schedule.STATUS_PUBLISHED.equals(slot.getStatus()) && !Schedule.STATUS_ENDED.equals(slot.getStatus()))
            throw new BizException(409, "班次已变更，请刷新");
        Attendance existing = personOfAttendance(slot.getId(), assignment.person());
        if (existing != null && (Attendance.isSigned(existing.getStatus())
                || Attendance.SOURCE_MANUAL.equals(existing.getStatusSource())))
            throw new BizException(409, "本班次已有考勤结论，请在考勤中心核对");
        applyAssignment(signin, slot, assignment.person(), existing, Attendance.STATUS_MAKEUP, true);
    }

    private void applyAssignment(Signin signin, Schedule slot, SchedulePerson person, Attendance existing,
                                 String status, boolean manual) {
        signin.setScheduleId(slot.getId());
        signin.setPersonId(person.getUserId());
        Attendance row = existing == null ? new Attendance() : existing;
        if (existing == null) {
            row.setScheduleId(slot.getId());
            row.setPersonId(person.getUserId());
            row.setPersonName(person.getPersonName());
            row.setCreatedAt(BusinessTime.now());
        }
        String previousStatus = Attendance.normalizedStatus(row.getStatus());
        row.setStatus(status);
        row.setStatusSource(manual ? Attendance.SOURCE_MANUAL : Attendance.SOURCE_AUTO);
        if (signin.getStudentNo() != null && !signin.getStudentNo().isBlank()) row.setStudentNo(signin.getStudentNo());
        row.setCheckedInAt(signin.getSignTime());
        row.setRecordTime(BusinessTime.now());
        if (manual && attendanceManagement != null) {
            var actor = com.pams.module.agent.core.ToolContext.current(null, null).getLoginUser();
            attendanceManagement.recordManualSignin(row, existing == null ? Attendance.STATUS_PENDING : previousStatus,
                    actor, signin.getRemark());
        } else attendanceRepository.save(row);
    }

    private Attendance personOfAttendance(Long scheduleId, SchedulePerson p) {
        return attendanceRepository.findByScheduleIdAndPersonId(scheduleId, p.getUserId()).orElse(null);
    }

    /**
     * 签到完成后通知（链路4）：有应签名单且实到达到应签人数时，发一次 SIGNIN_COMPLETED 事件。
     * 用内存 Set 去重，避免后续超额扫码重复触发。无名单/未达人数时不发。
     */
    void maybeNotifyCompleted(Long activityId) {
        if (eventPublisher == null || rosterService == null) {
            return;
        }
        SigninSummaryVO summary = rosterService.summary(activityId);
        long expected = summary.getExpected();
        long signed = summary.getSigned();
        if (expected == 0 || signed < expected) return;
        boolean formal = requiresVerifiedRosterEvidence(activityId);
        var completion = new Completion(activityId, formal);
        if (completedNotified.add(completion)) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) completedNotified.remove(completion);
                    }
                });
            }
            eventPublisher.publishEvent(new SigninCompletedEvent(activityId, signed, expected, formal));
        }
    }

    /** 校验 token 有效并解析活动 id（供公开接口读取核验字段配置，不校验活动存在，返回原始值） */
    public Long resolveActivityByToken(String token) {
        return resolveTokenEntry(token).getActivityId();
    }

    /** Must run before the public controller invokes a transactional tenant service. */
    public Long resolveOrgByToken(String token) {
        return resolveTokenEntry(token).getOrgId();
    }

    private TokenEntry resolveTokenEntry(String token) {
        TokenEntry entry = tenantJdbc == null ? tokenStore.get(token) : tenantJdbc.query("""
                SELECT a.id, a.org_id, a.checkin_expires_at, a.checkin_mode FROM activity a
                JOIN organization o ON o.id = a.org_id
                WHERE a.checkin_token = ? AND a.deleted = 0 AND o.status = 1 AND o.deleted = 0
                """, (rs, n) -> new TokenEntry(rs.getLong(1), rs.getObject(3, LocalDateTime.class),
                        rs.getLong(2), tokenMode(rs.getString(4))), token).stream().findFirst().orElse(null);
        if (entry == null) throw new BizException(2302, "签到码无效或已失效");
        if (entry.getExpiresAt() == null || !AttendanceWindow.now().isBefore(entry.getExpiresAt()))
            throw new BizException(2303, "签到码已过期，请刷新");
        return entry;
    }

    private static Signin.ScanMode tokenMode(String value) {
        return value == null ? null : Signin.ScanMode.valueOf(value);
    }

    public List<Signin> listByActivity(Long activityId, String keyword) {
        if (keyword != null && !keyword.isBlank()) {
            return repository.findByActivityIdAndNameContaining(activityId, keyword.trim());
        }
        return repository.findByActivityId(activityId);
    }

    public long count(Long activityId) {
        return repository.countByActivityId(activityId);
    }

    @Transactional
    public Signin create(SigninRequest req) {
        Signin s = new Signin();
        s.setActivityId(req.getActivityId());
        s.setPersonId(req.getPersonId());
        s.setName(req.getName());
        s.setStudentNo(req.getStudentNo());
        s.setClassName(req.getClassName());
        s.setIdentityType(req.getIdentityType());
        s.setSignType(req.getSignType() == Signin.SignType.SCAN ? Signin.SignType.SCAN : Signin.SignType.MANUAL);
        s.setSignTime(req.getSignTime() == null ? BusinessTime.now() : req.getSignTime());
        s.setLocation(req.getLocation());
        s.setPhone(req.getPhone());
        s.setRemark(req.getRemark());
        s.setCreatedAt(BusinessTime.now());
        if ("ATTEND".equals(req.getPurpose())) s.setPurpose("ATTEND");
        return saveManualRecord(s);
    }

    @Transactional
    public void recordSelfCheckin(Schedule schedule, Attendance attendance) {
        Signin signin = new Signin();
        signin.setScheduleId(schedule.getId());
        signin.setActivityId(schedule.getActivityId());
        signin.setPersonId(attendance.getPersonId());
        signin.setName(attendance.getPersonName());
        signin.setStudentNo(attendance.getStudentNo());
        signin.setSignType(Signin.SignType.SELF);
        signin.setSignTime(attendance.getCheckedInAt());
        signin.setCreatedAt(AttendanceWindow.now());
        repository.save(signin);
        maybeNotifyCompleted(schedule.getActivityId());
    }

    @Transactional
    public Signin saveManualRecord(Signin signin) {
        if (tenantJdbc!=null) activityRepository.lockById(signin.getActivityId())
                .filter(a -> a.getCancelledAt()==null && a.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                .orElseThrow(() -> new BizException(409,"关联活动不可用"));
        if (!"ATTEND".equals(signin.getPurpose())) bindManual(signin);
        return repository.save(signin);
    }

    @Transactional
    public void delete(Long id) {
        Signin signin = getEntity(id);
        if (tenantJdbc!=null) {
            activityRepository.lockById(signin.getActivityId())
                    .filter(a -> a.getCancelledAt()==null && a.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                    .orElseThrow(() -> new BizException(409,"已归档活动须保留签到凭证"));
            if (!tenantJdbc.queryForList("SELECT id FROM volunteer_record WHERE org_id=? AND signin_id=?",OrgContext.get(),id).isEmpty())
                throw new BizException(409,"志愿服务已引用此凭证，请先复核");
            if (!tenantJdbc.queryForList("SELECT id FROM credit_record WHERE org_id=? AND evidence_id=?",OrgContext.get(),id).isEmpty())
                throw new BizException(409,"已入账的签到凭证不可删除");
        }
        if (signin.getScheduleId() != null || isLegacyAttendanceEvidence(signin)) {
            throw new BizException(409, "此记录已关联班次，请在考勤中心修正并保留原始签到记录");
        }
        repository.delete(signin);
    }

    private boolean isLegacyAttendanceEvidence(Signin signin) {
        if (signin.getSignTime() == null || signin.getPersonId() == null) return false;
        return activitySchedules(signin.getActivityId()).stream()
                .filter(s -> signin.getSignTime().toLocalDate().equals(s.getScheduleDate()))
                .anyMatch(s -> attendanceRepository.findByScheduleIdAndPersonId(s.getId(), signin.getPersonId())
                        .filter(a -> signin.getSignTime().equals(a.getCheckedInAt())).isPresent());
    }

    public Signin getEntity(Long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(2301, "签到记录不存在"));
    }
}
