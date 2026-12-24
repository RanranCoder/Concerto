package com.pams.module.archive.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.PageBounds;

import com.pams.common.BizException;
import com.pams.common.PageResult;
import com.pams.common.OrgContext;
import com.pams.module.agent.core.ToolContext;
import com.pams.module.archive.dto.MaterialRequest;
import com.pams.module.archive.entity.FileRecord;
import com.pams.module.archive.entity.Material;
import com.pams.module.archive.repository.FileRecordRepository;
import com.pams.module.archive.repository.MaterialRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class MaterialService {
    private static final ObjectMapper REQUEST_JSON = new ObjectMapper();
    private final MaterialRepository repository;
    private final FileRecordRepository fileRecordRepository;
    private final FileService files;
    public MaterialService(MaterialRepository repository, FileRecordRepository fileRecordRepository, FileService files) {
        this.repository = repository;
        this.fileRecordRepository = fileRecordRepository;
        this.files = files;
    }

    public PageResult<Map<String, Object>> page(String keyword, String bizType, Long activityId, Long deptId,
                                                int page, int size) {
        page = PageBounds.page(page);
        size = PageBounds.size(size);
        Specification<Material> spec = (root, q, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim() + "%";
                ps.add(cb.or(cb.like(root.get("name"), like),
                        cb.like(root.get("description"), like),
                        cb.like(root.get("tag"), like)));
            }
            if (bizType != null && !bizType.isBlank()) ps.add(cb.equal(root.get("bizType"), bizType));
            if (activityId != null) ps.add(cb.equal(root.get("activityId"), activityId));
            if (deptId != null) ps.add(cb.equal(root.get("deptId"), deptId));
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Page<Material> p = repository.findAll(spec, PageRequest.of(page - 1, size, Sort.by(Sort.Direction.DESC, "id")));

        List<Material> content = p.getContent();
        Map<Long, String> filenames = filenamesOf(content);
        PageResult<Map<String, Object>> r = new PageResult<>();
        r.setRecords(content.stream().map(m -> toVo(m, filenames)).toList());
        r.setTotal(p.getTotalElements()); r.setCurrent(page); r.setSize(size);
        return r;
    }

    /** 批量取 fileId -> file_record.filename，避免逐个查询 N+1 */
    private Map<Long, String> filenamesOf(List<Material> materials) {
        List<Long> fileIds = materials.stream().map(Material::getFileId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (fileIds.isEmpty()) return Map.of();
        return fileRecordRepository.findAllById(fileIds).stream()
                .collect(java.util.stream.Collectors.toMap(FileRecord::getId, FileRecord::getFilename, (a, b) -> a));
    }

    public Map<String, Object> toVo(Material m, Map<Long, String> filenames) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", m.getId());
        vo.put("name", m.getName());
        vo.put("bizType", m.getBizType());
        vo.put("activityId", m.getActivityId());
        vo.put("deptId", m.getDeptId());
        vo.put("uploaderId", m.getUploaderId());
        vo.put("tag", m.getTag() == null ? "" : m.getTag());
        vo.put("description", m.getDescription() == null ? "" : m.getDescription());
        vo.put("fileId", m.getFileId());
        vo.put("originFilename", m.getFileId() == null ? null : filenames.get(m.getFileId()));
        vo.put("createdAt", m.getCreatedAt());
        return vo;
    }

    public Material getEntity(Long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(2401, "材料不存在"));
    }

    public Map<String,Object> detail(Long id) {
        Material material=getEntity(id);
        return toVo(material,filenamesOf(List.of(material)));
    }

    @Transactional
    public Material create(Long uploaderId, MaterialRequest req) {
        Material m = new Material();
        m.setUploaderId(uploaderId);
        if (req.getCreateRequestId() != null) {
            Long org = OrgContext.get();
            var current = ToolContext.current(null, null).getLoginUser();
            if (org == null || current == null || !org.equals(current.getOrgId()) || !current.getId().equals(uploaderId)) {
                throw new BizException(403, "无权限上传材料");
            }
            Long fileId = req.getFileId();
            if (fileId == null) throw new BizException(400, "重试标识需要已上传的文件");
            // 同一原始附件上的重试在检查回执之前串行化，回执随材料一同提交。
            fileRecordRepository.findByIdAndOrgId(fileId, org)
                    .orElseThrow(() -> new BizException(4001, "文件不存在"));
            String requestId = req.getCreateRequestId().toString();
            String requestHash = createRequestHash(req);
            var receipt = repository.findCreateReceipt(org, uploaderId, fileId, requestId);
            if (receipt.isPresent()) {
                var previous = receipt.get();
                if (!requestHash.equals(previous.getRequestHash())) {
                    throw new BizException(409, "此次提交已使用其他材料信息");
                }
                return repository.findById(previous.getId())
                        .orElseThrow(() -> new BizException(409, "该次提交的材料已删除"));
            }
            m.setCreateFileId(fileId);
            m.setCreateRequestId(requestId);
            m.setCreateRequestHash(requestHash);
        }
        apply(m, req);
        m.setDeleted(0);
        m.setCreatedAt(LocalDateTime.now());
        return repository.save(m);
    }

    private String createRequestHash(MaterialRequest req) {
        try {
            byte[] bytes = REQUEST_JSON.writeValueAsBytes(Arrays.asList(
                    req.getName(), req.getBizType(), req.getActivityId(), req.getDeptId(),
                    req.getTag(), req.getDescription()));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("无法生成材料提交摘要", ex);
        }
    }

    @Transactional
    public void update(Long id, MaterialRequest req) {
        apply(getEntity(id), req);
    }

    @Transactional
    public void delete(Long id) {
        Material m = getEntity(id);
        if (m.getActivityId()!=null) activities.lockForChildWrite(m.getActivityId());
        m.setDeleted(1);
        repository.save(m);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.pams.module.activity.service.ActivityService activities;

    private void apply(Material m, MaterialRequest req) {
        if (m.getActivityId()!=null) activities.lockForChildWrite(m.getActivityId());
        if (req.getActivityId()!=null) activities.lockForChildWrite(req.getActivityId());
        var ctx = ToolContext.current(null, null);
        var fileId = req.getFileId();
        boolean sensitive = FileSensitivity.isSensitiveType(req.getBizType());
        boolean newReference = !Objects.equals(fileId, m.getFileId());
        if (fileId != null && (newReference || (sensitive && !FileSensitivity.isSensitiveType(m.getBizType())))) {
            Long org = OrgContext.get();
            if (org == null || ctx.getLoginUser() == null || !org.equals(ctx.getLoginUser().getOrgId()))
                throw new BizException(4001, "文件不存在");
            FileRecord file = fileRecordRepository.findById(fileId)
                    .filter(f -> org.equals(f.getOrgId()))
                    .orElseThrow(() -> new BizException(4001, "文件不存在"));
            if (!Objects.equals(file.getUploaderId(), ctx.getUserId())) {
                files.getReadableRecord(fileId, ctx);
                if (sensitive && !ctx.hasPermission("file:sensitive:read")) throw new BizException(4001, "文件不存在");
            }
            if (sensitive) preserveSensitivity(file, req.getBizType());
        }
        // An older attachment might only be protected by this material relationship.
        if (m.getFileId() != null && FileSensitivity.isSensitiveType(m.getBizType()) &&
                (newReference || !sensitive)) {
            fileRecordRepository.findById(m.getFileId())
                    .filter(f -> f.getOrgId().equals(OrgContext.get()))
                    .ifPresent(f -> preserveSensitivity(f, m.getBizType()));
        }
        m.setName(req.getName());
        m.setBizType(req.getBizType());
        m.setActivityId(req.getActivityId());
        m.setDeptId(req.getDeptId());
        m.setTag(req.getTag());
        m.setDescription(req.getDescription());
        m.setFileId(req.getFileId());
    }

    private void preserveSensitivity(FileRecord file, String type) {
        if (!FileSensitivity.isSensitiveType(file.getBizType())) file.setBizType(FileSensitivity.normalizeType(type));
    }

    /** 材料归档树：activityId -> bizType -> 材料列表（替代手工"12月26日"汇总包） */
    public List<Map<String, Object>> tree(Long activityId) {
        List<Material> all;
        if (activityId != null) {
            all = repository.findAll((root, q, cb) -> cb.equal(root.get("activityId"), activityId),
                    Sort.by(Sort.Direction.DESC, "id"));
        } else {
            all = repository.findAll(Sort.by(Sort.Direction.DESC, "id"));
        }
        Map<Long, List<Material>> byActivity = new LinkedHashMap<>();
        for (Material m : all) {
            byActivity.computeIfAbsent(m.getActivityId(), k -> new ArrayList<>()).add(m);
        }
        Map<Long, String> filenames = filenamesOf(all);
        List<Map<String, Object>> result = new ArrayList<>();
        byActivity.forEach((aid, list) -> {
            Map<String, List<Map<String, Object>>> byType = new LinkedHashMap<>();
            for (Material m : list) {
                byType.computeIfAbsent(m.getBizType(), k -> new ArrayList<>()).add(toVo(m, filenames));
            }
            List<Map<String, Object>> types = new ArrayList<>();
            byType.forEach((t, materials) -> {
                Map<String, Object> typeNode = new LinkedHashMap<>();
                typeNode.put("bizType", t);
                typeNode.put("materials", materials);
                types.add(typeNode);
            });
            Map<String, Object> activityNode = new LinkedHashMap<>();
            activityNode.put("activityId", aid);
            activityNode.put("bizTypes", types);
            result.add(activityNode);
        });
        return result;
    }
}
