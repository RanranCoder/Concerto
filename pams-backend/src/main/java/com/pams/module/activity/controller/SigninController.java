package com.pams.module.activity.controller;

import com.pams.common.BizException;
import com.pams.common.Result;
import com.pams.module.activity.dto.SigninRequest;
import com.pams.module.activity.entity.Signin;
import com.pams.module.activity.entity.SigninFieldConfig;
import com.pams.module.activity.service.SigninRosterService;
import com.pams.module.activity.service.SigninService;
import com.pams.security.LoginUser;
import com.pams.security.SigninRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/signins")
public class SigninController {
    private final SigninService service;
    private final SigninRosterService rosterService;
    @Autowired
    private SigninRateLimiter scanLimiter;

    public SigninController(SigninService service) { this(service, null); }
    @Autowired
    public SigninController(SigninService service, SigninRosterService rosterService) {
        this.service = service;
        this.rosterService = rosterService;
    }

    /** 签到记录含姓名/学号等个人信息：查看需 checkin:view（V7 种子：全体角色含干事） */
    @PreAuthorize("hasAuthority('checkin:view')")
    @GetMapping
    public Result<List<Signin>> list(@RequestParam Long activityId,
                                     @RequestParam(required = false) String keyword) {
        return Result.ok(service.listByActivity(activityId, keyword));
    }

    @PreAuthorize("hasAuthority('checkin:export')")
    @GetMapping("/export")
    public Result<List<Signin>> export(@RequestParam Long activityId,@RequestParam(required=false) String keyword) {
        return Result.ok(service.listByActivity(activityId,keyword));
    }

    /** 手动补签/登记：checkin:manage */
    @PreAuthorize("hasAuthority('checkin:manage')")
    @PostMapping
    public Result<Signin> create(@Valid @RequestBody SigninRequest req) {
        return Result.ok(service.create(req));
    }

    /** 生成活动唯一扫码签到码：checkin:manage（刷新即作新旧码） */
    @PreAuthorize("hasAuthority('checkin:manage')")
    @PostMapping("/token")
    public Result<Map<String, Object>> generateToken(@RequestBody TokenRequest body,
                                                     HttpServletRequest request) {
        Long activityId = body.activityId();
        if (activityId == null) throw new BizException(400, "活动ID不能为空");
        var t = service.generateToken(activityId, body.scanMode());
        // 依据当前请求的 scheme + Host 拼扫码 URL origin（部署在反向代理后时取 X-Forwarded-Host，回退到 Host）
        String forwardedHost = request.getHeader("X-Forwarded-Host");
        String host = (forwardedHost != null && !forwardedHost.isBlank()) ? forwardedHost : request.getHeader("Host");
        String origin = request.getScheme() + "://" + (host != null ? host : "localhost");
        t.setQrContent(origin + "/signin/" + t.getToken());
        Map<String, Object> resp = new HashMap<>();
        resp.put("token", t.getToken());
        resp.put("activityId", activityId);
        resp.put("expiresAt", t.getExpiresAt());
        resp.put("scanMode", t.getScanMode());
        resp.put("qrContent", t.getQrContent());
        return Result.ok(resp);
    }

    public record TokenRequest(Long activityId, Signin.ScanMode scanMode) {}

    @PreAuthorize("hasAuthority('checkin:manage')")
    @GetMapping("/{activityId}/token")
    public Result<com.pams.module.activity.dto.SigninTokenDTO> currentToken(@PathVariable Long activityId) {
        return Result.ok(service.currentToken(activityId));
    }

    /** 关闭签到：使该活动当前码作废（停止扫码）；重开即再次生成新码 */
    @PreAuthorize("hasAuthority('checkin:manage')")
    @PostMapping("/{activityId}/close")
    public Result<Void> close(@PathVariable Long activityId) {
        service.revokeToken(activityId);
        return Result.ok();
    }

    /**
     * 普通活动可公开扫码，排班考勤使用已登录账号。兼容两种 body：
     *   旧格式：{token, name, studentNo}
     *   新格式：{token, fields: {姓名, 学号, 手机号, 班级, 身份}}
     * 签到日期和时间由服务端判定。
     */
    @PostMapping("/scan")
    public Result<Signin> scan(@RequestBody Map<String, Object> body,
                               @AuthenticationPrincipal LoginUser current,
                               HttpServletRequest request) {
        scanLimiter.source(request);
        return scan(body, current);
    }

    public Result<Signin> scan(Map<String, Object> body, LoginUser current) {
        String token = asString(body.get("token"));
        if (token == null || token.isBlank() || token.length() > 64) throw new BizException(400, "签到码无效");
        // 从 name/studentNo 或 fields 提取，统一拼成 fields Map 交给 service
        Map<String, String> fields = new HashMap<>();
        @SuppressWarnings("unchecked")
        Object rawFields = body.get("fields");
        if (rawFields instanceof Map) {
            if (((Map<?, ?>) rawFields).size() > 50) throw new BizException(400, "签到字段过多");
            for (Map.Entry<?, ?> e : ((Map<?, ?>) rawFields).entrySet()) {
                Object v = e.getValue();
                if (v == null) continue;
                String key = String.valueOf(e.getKey());
                String value = String.valueOf(v);
                if (key.length() > 50 || value.length() > 200)
                    throw new BizException(400, "签到字段过长");
                fields.put(key, value);
            }
        }
        String name = nonNullString(fields.get("姓名"), asString(body.get("name")));
        String studentNo = nonNullString(fields.get("学号"), asString(body.get("studentNo")));
        Long previous=com.pams.common.OrgContext.get();
        try {
            com.pams.common.OrgContext.set(service.resolveOrgByToken(token));
            if (scanLimiter != null) scanLimiter.code(token);
            if (body.get("purpose")==null && body.get("scheduleId")==null)
                return Result.ok(service.scanSignin(token, name, studentNo, fields, current));
            Long scheduleId = null;
            try {
                if (body.get("scheduleId")!=null) scheduleId=Long.valueOf(body.get("scheduleId").toString());
            } catch (NumberFormatException e) { throw new BizException(400,"班次编号无效"); }
            return Result.ok(service.scanSignin(token,name,studentNo,fields,current,asString(body.get("purpose")),scheduleId));
        } finally {
            if(previous==null)com.pams.common.OrgContext.clear();else com.pams.common.OrgContext.set(previous);
        }
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /**
     * 扫码落地页配置（公开、免登录）：按 token 查活动 + 返回该活动核验字段配置。
     */
    @GetMapping("/scan-config")
    public Result<Map<String, Object>> scanConfig(@RequestParam String token) {
        Long previous=com.pams.common.OrgContext.get();
        try {
            Long orgId = service.resolveOrgByToken(token);
            com.pams.common.OrgContext.set(orgId);
            Long activityId = service.resolveActivityByToken(token);
            if (rosterService == null) throw new BizException(500, "服务不可用");
            List<SigninFieldConfig> fields = rosterService.getFields(activityId);
            Map<String, Object> resp = new HashMap<>();
            resp.put("activityId", activityId);
            resp.put("orgId", orgId);
            resp.put("accountRequired", service.scanRequiresAccount(activityId));
            if (Boolean.TRUE.equals(resp.get("accountRequired"))) resp.put("shifts",service.openShifts(activityId));
            resp.put("fields", fields);
            return Result.ok(resp);
        } finally {
            if(previous==null)com.pams.common.OrgContext.clear();else com.pams.common.OrgContext.set(previous);
        }
    }

    /** 取第一个非空值（新格式优先），全空则返回 null */
    private static String nonNullString(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    @PreAuthorize("hasAuthority('checkin:manage')")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('checkin:view')")
    @GetMapping("/{activityId}/count")
    public Result<Long> count(@PathVariable Long activityId) {
        return Result.ok(service.count(activityId));
    }
}
