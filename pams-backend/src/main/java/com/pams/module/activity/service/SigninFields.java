package com.pams.module.activity.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.BizException;
import com.pams.module.activity.entity.Signin;

import java.util.LinkedHashMap;
import java.util.Map;

/** Shared roster comparison and mapping for QR, manual backfill and history. */
final class SigninFields {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> FIELD_MAP = new TypeReference<>() {};

    private SigninFields() {}

    static String normalized(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static Map<String, String> read(String json) {
        if (json == null) return Map.of();
        try {
            Map<String, String> values = JSON.readValue(json, FIELD_MAP);
            return values == null ? Map.of() : values;
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    static String write(Map<String, String> fields) {
        try {
            return JSON.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            throw new BizException(2404, "签到字段序列化失败");
        }
    }

    static Map<String, String> apply(Signin signin, Map<String, String> fields, String name, String studentNo) {
        signin.setName(normalized(name));
        signin.setStudentNo(normalized(studentNo));
        Map<String, String> submitted = fields == null ? Map.of() : fields;
        signin.setPhone(normalized(submitted.get("手机号")));
        signin.setClassName(normalized(submitted.get("班级")));
        signin.setIdentityType(normalized(submitted.get("身份")));
        var saved = fixedAndCustom(signin, submitted);
        signin.setFieldsJson(saved.isEmpty() ? null : write(saved));
        return saved;
    }

    static Map<String,String> identity(Map<String,String> fields) {
        var identity = new LinkedHashMap<String,String>();
        fields.forEach((key,value) -> {
            if (!key.contains("备注") && !key.equalsIgnoreCase("remark")) put(identity,key,value);
        });
        return identity;
    }

    static Map<String, String> evidence(Signin signin) {
        return fixedAndCustom(signin, read(signin.getFieldsJson()));
    }

    private static Map<String, String> fixedAndCustom(Signin signin, Map<String, String> extra) {
        var fields = new LinkedHashMap<String, String>();
        extra.forEach((key, value) -> put(fields, key, value));
        // Fixed columns are authoritative, even if an old JSON value disagrees.
        put(fields, "姓名", signin.getName());
        put(fields, "学号", signin.getStudentNo());
        put(fields, "手机号", signin.getPhone());
        put(fields, "班级", signin.getClassName());
        put(fields, "身份", signin.getIdentityType());
        return fields;
    }

    private static void put(Map<String, String> fields, String key, String value) {
        String normalized = normalized(value);
        if (normalized == null) fields.remove(key);
        else fields.put(key, normalized);
    }

    static boolean matches(Map<String, String> roster, Map<String, String> submission) {
        boolean hasEvidence = false;
        for (var field : identity(roster).entrySet()) {
            String expected = normalized(field.getValue());
            if (expected == null) continue;
            if (!expected.equals(normalized(submission.get(field.getKey())))) return false;
            hasEvidence = true;
        }
        return hasEvidence;
    }
}
