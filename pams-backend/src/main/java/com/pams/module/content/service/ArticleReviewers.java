package com.pams.module.content.service;

import com.pams.common.OrgContext;
import com.pams.module.permission.service.TenantAuthorizationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Stream;

@Service
public class ArticleReviewers {
    private final JdbcTemplate db;
    private final TenantAuthorizationService authorization;

    public ArticleReviewers(JdbcTemplate db,TenantAuthorizationService authorization) {
        this.db=db;
        this.authorization=authorization;
    }

    public static boolean independent(Long author, Long reviewer) {
        return author!=null && reviewer!=null && !author.equals(reviewer);
    }

    private Stream<Long> candidates() {
        return db.queryForList("SELECT id FROM sys_user WHERE org_id=? AND deleted=0 AND status=1 ORDER BY id",
                Long.class,OrgContext.get()).stream().filter(id -> {
            var permissions=authorization.business(id);
            return permissions.contains("content:view") && permissions.contains("article:review");
        });
    }

    public List<Long> recipients(Long author) {
        return candidates().filter(user -> independent(author,user)).toList();
    }

    // Two distinct reviewers suffice to determine availability for any author on a page.
    public List<Long> sample() {
        return candidates().limit(2).toList();
    }
}
