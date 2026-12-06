package com.pams.module.activity.dto;

import lombok.Data;
import com.pams.module.activity.entity.Signin;

import java.time.LocalDateTime;

@Data
public class SigninTokenDTO {
    private String token;
    private Long activityId;
    private LocalDateTime expiresAt;
    private Signin.ScanMode scanMode;
    /** 扫码 URL：{origin}/signin/{token}，由 controller 依据请求 origin 拼好 */
    private String qrContent;
}
