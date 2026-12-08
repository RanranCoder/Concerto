package com.pams.module.archive.service;

import com.pams.common.BizException;
import com.pams.common.OrgContext;
import com.pams.module.archive.entity.FileRecord;
import com.pams.module.archive.repository.FileRecordRepository;
import com.pams.security.LoginUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class FileUploadService {
    private final FileStorageService storage;
    private final FileRecordRepository records;
    private final TransactionTemplate transaction;

    public FileUploadService(FileStorageService storage, FileRecordRepository records,
                             PlatformTransactionManager transactions) {
        this.storage = storage;
        this.records = records;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public FileRecord upload(MultipartFile file, String bizType, LoginUser current, UUID requestId) {
        Long org = OrgContext.get();
        if (current == null || org == null || !org.equals(current.getOrgId())) {
            throw new BizException(403, "无权限上传文件");
        }
        String key = requestId.toString();
        Long uploader = current.getId();
        String hash = fingerprint(file, bizType);
        var receipt = records.findByOrgIdAndUploaderIdAndUploadRequestId(org, uploader, key);
        if (receipt.isPresent()) return replay(receipt.get(), hash);

        try {
            return transaction.execute(status -> storage.store(file, bizType, uploader, key, hash));
        } catch (DataIntegrityViolationException error) {
            // 并发请求可能已抢先提交，失败的事务退出后再读取已生效的记录。
            return records.findByOrgIdAndUploaderIdAndUploadRequestId(org, uploader, key)
                    .map(record -> replay(record, hash))
                    .orElseThrow(() -> error);
        }
    }

    private FileRecord replay(FileRecord record, String hash) {
        if (!hash.equals(record.getUploadRequestHash())) {
            throw new BizException(409, "此次提交已使用其他文件或材料类型");
        }
        return record;
    }

    private String fingerprint(MultipartFile file, String bizType) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            addField(digest, file.getOriginalFilename());
            addField(digest, bizType);
            try (var input = new DigestInputStream(file.getInputStream(), digest)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw new BizException(4001, "文件读取失败");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成文件提交摘要", e);
        }
    }

    private void addField(MessageDigest digest, String value) {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value == null ? -1 : bytes.length).array());
        digest.update(bytes);
    }
}
