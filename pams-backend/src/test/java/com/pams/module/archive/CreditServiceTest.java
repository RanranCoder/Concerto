package com.pams.module.archive;

import com.pams.module.archive.dto.CreditRequest;
import com.pams.module.archive.entity.CreditRecord;
import com.pams.module.archive.repository.CreditRecordRepository;
import com.pams.module.archive.service.CreditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreditServiceTest {

    CreditRecordRepository repo;
    CreditService service;

    @BeforeEach
    void setup() {
        repo = mock(CreditRecordRepository.class);
        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        com.pams.common.OrgContext.set(1L);
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("2024001"))).thenReturn(java.util.List.of(
                java.util.Map.of("id",7L,"student_no","2024001","real_name","张三")));
        service = new CreditService(repo, jdbc);
    }

    @org.junit.jupiter.api.AfterEach
    void clearOrg() { com.pams.common.OrgContext.clear(); }

    private CreditRequest req(BigDecimal credit) {
        CreditRequest r = new CreditRequest();

        r.setPersonName("张三");
        r.setStudentNo("2024001");

        r.setProject("志愿服务");
        r.setCredit(credit);
        r.setBasis("PARTICIPATE");
        r.setRemark("note");
        return r;
    }

    @Test
    void create_roundsCreditToTwoDecimals() {
        when(repo.save(any(CreditRecord.class))).thenAnswer(inv -> {
            CreditRecord c = inv.getArgument(0);
            c.setId(1L);
            return c;
        });

        CreditRecord saved = service.create(99L, req(new BigDecimal("0.5")));

        assertThat(saved.getCredit()).isEqualByComparingTo(new BigDecimal("0.50"));
        assertThat(saved.getCredit().setScale(2, RoundingMode.HALF_UP)).isEqualTo(new BigDecimal("0.50"));
        assertThat(saved.getRecordBy()).isEqualTo(99L);
        assertThat(saved.getBasis()).isEqualTo("PARTICIPATE");
        verify(repo).save(any(CreditRecord.class));
    }

    @Test
    void create_accumulatesCreditWithTwoDecimalPrecision() {
        when(repo.save(any(CreditRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        CreditRecord a = service.create(99L, req(new BigDecimal("1.1")));
        CreditRecord b = service.create(99L, req(new BigDecimal("2.2")));

        BigDecimal sum = a.getCredit().add(b.getCredit());
        assertThat(sum.setScale(2, RoundingMode.HALF_UP)).isEqualByComparingTo(new BigDecimal("3.30"));
    }

    @Test
    void rejectsExcessPrecisionAndNonPositiveValues() {
        for (var value : java.util.List.of("1.235","0","-1","100")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(99L,req(new BigDecimal(value))))
                    .isInstanceOf(com.pams.common.BizException.class);
        }
        org.mockito.Mockito.verifyNoInteractions(repo);
    }
}
