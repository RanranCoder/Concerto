package com.pams.module.knowledge.retriever;

import com.pams.module.agent.core.ToolContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 检查三元组和降级查询的参数与 SQL 顺序匹配。
class ChunkSearchRepositoryTest {

    private JdbcTemplate jdbc;
    private ChunkSearchRepository repo;

    @BeforeEach
    void setUp() {
        jdbc = Mockito.mock(JdbcTemplate.class);
        repo = new ChunkSearchRepository(jdbc, new QueryTokenizer());
    }

    private static ToolContext ctxWithAuthorities() {
        List<SimpleGrantedAuthority> auths = new ArrayList<>();
        auths.add(new SimpleGrantedAuthority("ROLE_TEACHER"));
        for (String c : List.of("activity:view", "notice:view", "kb:read", "material:view")) {
            auths.add(new SimpleGrantedAuthority(c));
        }
        return new ToolContext(null, auths, 1L, "st_test");
    }

    @SuppressWarnings("unchecked")
    private Object[] captureTrigramArgs(String query) {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        repo.fulltextT1(query, ctxWithAuthorities(), 7);

        ArgumentCaptor<String> sqlCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCap = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).query(sqlCap.capture(), any(RowMapper.class), argsCap.capture());

        for (int i = 0; i < sqlCap.getAllValues().size(); i++) {
            String sql = sqlCap.getAllValues().get(i);
            assertThat(argsCap.getAllValues().get(i)).hasSize((int) sql.chars().filter(ch -> ch == '?').count());
        }

        assertThat(sqlCap.getAllValues().getFirst()).contains("c.title ILIKE ? OR c.content ILIKE ?");
        return argsCap.getAllValues().getFirst();
    }

    @Test
    void trigramBindsTenantAndAuthoritiesBeforeSearchPatterns() {
        Object[] args = captureTrigramArgs("青松岭联调");

        assertThat(args[0]).isEqualTo(1L);
        assertThat(Arrays.asList(args).subList(1, args.length - 3))
                .containsExactlyInAnyOrderElementsOf(ctxWithAuthorities().getAuthorities());
    }

    @Test
    void trigramMatchesBothTitleAndContent() {
        Object[] args = captureTrigramArgs("青松岭联调");

        assertThat(Arrays.asList(args).subList(args.length - 3, args.length - 1))
                .containsExactly("%青松岭联调%", "%青松岭联调%");
    }

    @Test
    void trigramBindsLimitLast() {
        Object[] args = captureTrigramArgs("青松岭联调");

        assertThat(args[args.length - 1]).isEqualTo(7);
    }

    @Test
    void likeFallbackAlsoLinesUp() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        repo.likeT1("青松岭", ctxWithAuthorities(), 5);

        ArgumentCaptor<String> sqlCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCap = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sqlCap.capture(), any(RowMapper.class), argsCap.capture());

        long placeholders = sqlCap.getValue().chars().filter(ch -> ch == '?').count();
        assertThat((long) argsCap.getValue().length)
                .as("降级路径同样要满足占位符与参数配对")
                .isEqualTo(placeholders);
    }

    @Test
    void t2TitleQueryAlsoLinesUp() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        repo.titleMatchT2("模板", ctxWithAuthorities(), 3);

        ArgumentCaptor<String> sqlCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCap = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sqlCap.capture(), any(RowMapper.class), argsCap.capture());

        long placeholders = sqlCap.getValue().chars().filter(ch -> ch == '?').count();
        assertThat((long) argsCap.getValue().length).isEqualTo(placeholders);
    }
}
