package com.pams.module.archive;

import com.pams.module.archive.entity.FileRecord;
import com.pams.module.archive.repository.FileRecordRepository;
import com.pams.module.archive.service.FileStorageService;
import com.pams.common.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileStorageServiceTest {

    @Test
    void sanitize_rejectsDangerousName() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        String safe = svc.sanitize("../../evil/名单.xlsx");
        assertThat(safe).doesNotContain("..").doesNotContain("/");
    }

    @Test
    void detectBizType_fromExtension() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        assertThat(svc.bizTypeOf("策划书.docx")).isEqualTo("PLAN");
        assertThat(svc.bizTypeOf("签到表.xlsx")).isEqualTo("SIGNIN");
        assertThat(svc.bizTypeOf("照片.jpg")).isEqualTo("PHOTO");
    }

    @Test
    void sanitize_dropsOfficeTempPrefix() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        assertThat(svc.sanitize("~$名单.xlsx")).isEqualTo("名单.xlsx");
    }

    @Test
    void sanitize_keepsDangerousNameNullFree() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        // Windows 文件系统不允许 NUL 字节（字符串程序化构造，避免源码含裸控制字节）
        String dirty = "bad" + (char) 0 + "name.docx";
        assertThat(svc.sanitize(dirty)).doesNotContain("" + (char) 0);
    }

    @Test
    void sanitize_rejectsControlCharactersBeforePathParsing() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        // 控制字符先于 Path.of 被剥离，Windows 上不会抛 InvalidPathException
        assertThat(svc.sanitize("ok" + (char) 10 + "name.docx")).isEqualTo("okname.docx");
    }

    @Test
    void sanitize_keepsSpaceHyphenUnderscoreDot() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        // 空格/连字符/下划线/点/中文/数字均为安全字符，不应被正则误删
        assertThat(svc.sanitize("2026 汇报-方案_v1.0 终稿.docx")).isEqualTo("2026 汇报-方案_v1.0 终稿.docx");
    }

    @Test
    void sanitize_removesDelControlChar() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        // DEL（0x7F）也属于控制字符，应一并移除
        String dirty = "bad" + (char) 0x7F + "name.docx";
        assertThat(svc.sanitize(dirty)).isEqualTo("badname.docx");
    }

    @Test
    void bizType_detectsScheduleAndAttendanceAndInvoice() {
        FileStorageService svc = new FileStorageService(java.nio.file.Path.of("target/uploads"));
        assertThat(svc.bizTypeOf("排班表.xlsx")).isEqualTo("SCHEDULE");
        assertThat(svc.bizTypeOf("值班安排.docx")).isEqualTo("SCHEDULE");
        assertThat(svc.bizTypeOf("考勤汇总.xlsx")).isEqualTo("ATTENDANCE");
        assertThat(svc.bizTypeOf("发票.pdf")).isEqualTo("INVOICE");
        assertThat(svc.bizTypeOf("新闻稿.docx")).isEqualTo("NEWS");
        assertThat(svc.bizTypeOf("推文稿.docx")).isEqualTo("ARTICLE");
        assertThat(svc.bizTypeOf("演示.pptx")).isEqualTo("PPT");
        assertThat(svc.bizTypeOf("随手拍.jpg")).isEqualTo("PHOTO");
        assertThat(svc.bizTypeOf("其他.png")).isEqualTo("PHOTO");
        assertThat(svc.bizTypeOf("notes.txt")).isEqualTo("OTHER");
    }

    @Test
    void store_writesFileAndPersistsRecord() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "名单.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "hello".getBytes());
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("pams-upload");
        FileRecordRepository repo = mock(FileRecordRepository.class);
        when(repo.save(org.mockito.ArgumentMatchers.any(FileRecord.class)))
                .thenAnswer(inv -> { FileRecord r = inv.getArgument(0); r.setId(1L); return r; });
        FileStorageService svc = new FileStorageService(root.toString(), repo);

        FileRecord rec = svc.store(file, null, 1L);

        assertThat(rec.getFilename()).isEqualTo("名单.xlsx");
        assertThat(rec.getPath()).startsWith("20");
        assertThat(rec.getSize()).isEqualTo(5L);
        assertThat(rec.getBizType()).isEqualTo("ROSTER");
        assertThat(root.resolve(rec.getPath())).exists();
        verify(repo).save(org.mockito.ArgumentMatchers.any(FileRecord.class));
    }

    @Test
    void store_usesExplicitBizType() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "签到表.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "data".getBytes());
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("pams-upload");
        FileRecordRepository repo = mock(FileRecordRepository.class);
        when(repo.save(org.mockito.ArgumentMatchers.any(FileRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        FileStorageService svc = new FileStorageService(root.toString(), repo);

        FileRecord rec = svc.store(file, "SIGNIN", 1L);

        assertThat(rec.getBizType()).isEqualTo("SIGNIN");
        assertThat(rec.getPath()).startsWith("20");
    }

    @Test
    void store_rejectsDangerousExtension() throws Exception {
        // 危险扩展名黑名单：.exe/.jsp/.html/.svg 等一律拒绝，不落盘不写库
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("pams-upload");
        FileRecordRepository repo = mock(FileRecordRepository.class);
        FileStorageService svc = new FileStorageService(root.toString(), repo);

        for (String ext : new String[]{".exe", ".jsp", ".php", ".sh", ".bat", ".cmd", ".ps1", ".html", ".htm", ".svg", ".jspx", ".war", ".php3"}) {
            MockMultipartFile file = new MockMultipartFile("file", "恶意文件" + ext,
                    "application/octet-stream", "evil".getBytes());
            assertThatThrownBy(() -> svc.store(file, null, 1L))
                    .isInstanceOf(BizException.class)
                    .hasMessage("不允许上传该文件类型");
        }
        verify(repo, never()).save(org.mockito.ArgumentMatchers.any(FileRecord.class));
    }

    @Test
    void store_allowsNormalExtensions() throws Exception {
        // 正常文档不误伤：.xlsx/.docx/.pdf/.jpg/.png/.pptx/.txt 均应放行
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("pams-upload");
        FileRecordRepository repo = mock(FileRecordRepository.class);
        when(repo.save(org.mockito.ArgumentMatchers.any(FileRecord.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        FileStorageService svc = new FileStorageService(root.toString(), repo);

        for (String name : new String[]{"名单.xlsx", "策划书.docx", "汇总.pdf", "照片.jpg", "图片.png", "演示.pptx", "notes.txt"}) {
            MockMultipartFile file = new MockMultipartFile("file", name,
                    "application/octet-stream", "data".getBytes());
            svc.store(file, null, 1L);
        }
        verify(repo, org.mockito.Mockito.times(7)).save(org.mockito.ArgumentMatchers.any(FileRecord.class));
    }

    @Test
    void store_rejectsNonWhitelistedExtensions() throws Exception {
        // S4 白名单：不在允许清单（Office/图片/文本/压缩包）之外的类型拒绝——
        // 视频等即使"无害"也不允许，白名单收紧上传面
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("pams-upload");
        FileRecordRepository repo = mock(FileRecordRepository.class);
        FileStorageService svc = new FileStorageService(root.toString(), repo);

        for (String name : new String[]{"视频.mp4", "音频.mp3", "无扩展名文件", "脚本.js"}) {
            MockMultipartFile file = new MockMultipartFile("file", name,
                    "application/octet-stream", "data".getBytes());
            assertThatThrownBy(() -> svc.store(file, null, 1L))
                    .isInstanceOf(BizException.class)
                    .hasMessage("不允许上传该文件类型");
        }
        verify(repo, never()).save(org.mockito.ArgumentMatchers.any(FileRecord.class));
    }
}
