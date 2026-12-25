package com.pams.module.archive.service;

import com.pams.module.archive.entity.FileRecord;
import com.pams.module.archive.repository.FileRecordRepository;
import com.pams.module.archive.repository.MaterialRepository;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

@Component
public class FileSensitivity {
    private static final Set<String> TYPES = Set.of("SIGNIN", "SCHEDULE", "ROSTER", "ATTENDANCE", "INVOICE", "PARTY_LETTER_RECEIPT", "PARTY_ENTRY_RECEIPT");
    private final FileRecordRepository files;
    private final MaterialRepository materials;

    public FileSensitivity(FileRecordRepository files, MaterialRepository materials) {
        this.files = files;
        this.materials = materials;
    }

    public boolean isSensitive(FileRecord file) {
        return isSensitiveType(file.getBizType())
                || materials.hasSensitiveFileReference(file.getOrgId(), file.getId(), TYPES);
    }

    public boolean isSensitive(Long orgId, Long fileId) {
        return fileId != null && files.findById(fileId)
                .filter(file -> orgId.equals(file.getOrgId()))
                .map(this::isSensitive).orElse(false);
    }

    static boolean isSensitiveType(String type) {
        return TYPES.contains(normalizeType(type));
    }

    static String normalizeType(String type) {
        return type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
    }
}
