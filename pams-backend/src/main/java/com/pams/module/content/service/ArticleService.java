package com.pams.module.content.service;

import com.pams.common.PageBounds;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.BizException;
import com.pams.common.PageResult;
import com.pams.module.activity.repository.ActivityRepository;
import com.pams.module.content.dto.ArticleRequest;
import com.pams.module.content.dto.PublishRequest;
import com.pams.module.content.dto.StatsRequest;
import com.pams.module.content.entity.Article;
import com.pams.module.content.repository.ArticleRepository;
import com.pams.module.notification.event.ArticleAssignedEvent;
import com.pams.module.notification.event.ArticlePublishedEvent;
import com.pams.module.notification.event.ArticleReviewedEvent;
import com.pams.module.notification.event.ArticleSubmittedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ArticleService {
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;

    /** Shared native/agent optimistic version; never overwrite concurrent native edits. */
    @Transactional
    public Article agentChange(Long id,Long expectedRevision,ArticleRequest request,Long userId,boolean manager,boolean submission) {
        Article article=getEntity(id);
        lockParent(article);
        entityManager.refresh(article,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(!java.util.Objects.equals(expectedRevision,article.getRevision()))throw new BizException(409,"稿件已变化，请重读并重新预览");
        if(submission)submit(id,userId,manager);else update(id,request,userId,manager);
        repository.flush();return article;
    }
    @Autowired
    private com.pams.module.notification.service.NotificationReminderService reminders;
    @org.springframework.beans.factory.annotation.Autowired
    private ArticleReviewers reviewers;
    private final ArticleRepository repository;
    private final ActivityRepository activityRepository;
    private final ApplicationEventPublisher eventPublisher;
    private static final ObjectMapper OM = new ObjectMapper();

    public ArticleService(ArticleRepository repository) {
        this(repository, null, null);
    }

    @Autowired
    public ArticleService(ArticleRepository repository, ActivityRepository activityRepository,
                          ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.activityRepository = activityRepository;
        this.eventPublisher = eventPublisher;
    }

    public static boolean isLeader(String roleCode) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("article:manage"));
    }

    public PageResult<Map<String, Object>> page(String status, String type, String keyword, Long activityId,
                                                int page, int size) {
        page = PageBounds.page(page);
        size = PageBounds.size(size);
        Page<Article> p = repository.findAll((root, q, cb) -> {
            var preds = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim() + "%";
                preds.add(cb.or(cb.like(root.get("title"), like), cb.like(root.get("summary"), like)));
            }
            if (status != null && !status.isBlank()) {
                preds.add(cb.equal(root.get("status"), parseEnum(Article.ArticleStatus.class, status)));
            }
            if (type != null && !type.isBlank()) {
                preds.add(cb.equal(root.get("articleType"), parseEnum(Article.ArticleType.class, type)));
            }
            if (activityId != null) {
                preds.add(cb.equal(root.get("activityId"), activityId));
            }
            return cb.and(preds.toArray(new jakarta.persistence.criteria.Predicate[0]));
        }, PageRequest.of(page - 1, size, Sort.by(Sort.Direction.DESC, "id")));

        PageResult<Map<String, Object>> r = new PageResult<>();
        var sample = reviewers!=null && p.getContent().stream().anyMatch(a -> a.getStatus()==Article.ArticleStatus.PENDING)
                ? reviewers.sample() : List.<Long>of();
        r.setRecords(p.getContent().stream().map(a -> {
            var item = toVo(a);
            if (a.getStatus()==Article.ArticleStatus.PENDING)
                item.put("reviewerAvailable",sample.stream().anyMatch(id -> ArticleReviewers.independent(a.getAuthorId(),id)));
            return item;
        }).toList());
        r.setTotal(p.getTotalElements());
        r.setCurrent(page);
        r.setSize(size);
        return r;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value) {
        return Enum.valueOf(type, value);
    }

    public Map<String,Object> detail(Long id) {
        return toVo(repository.findById(id).orElseThrow(() -> new BizException(2001,"推文不存在")));
    }

    private Map<String, Object> toVo(Article a) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", a.getId());
        vo.put("revision", a.getRevision());
        vo.put("title", a.getTitle());
        vo.put("summary", a.getSummary() == null ? "" : a.getSummary());
        vo.put("content", a.getContent() == null ? "" : a.getContent());
        vo.put("coverUrl", a.getCoverUrl() == null ? "" : a.getCoverUrl());
        vo.put("activityId", a.getActivityId());
        vo.put("activityName", activityNameOf(a.getActivityId()));
        vo.put("articleType", a.getArticleType() == null ? "REPORT" : a.getArticleType().name());
        vo.put("status", a.getStatus() == null ? "DRAFT" : a.getStatus().name());
        vo.put("authorId", a.getAuthorId());
        vo.put("reviewerId", a.getReviewerId());
        vo.put("reviewComment", a.getReviewComment() == null ? "" : a.getReviewComment());
        vo.put("imageUrls", parseImageUrls(a.getImageUrls()));
        vo.put("deadline", a.getDeadline());
        vo.put("wxUrl", a.getWxUrl() == null ? "" : a.getWxUrl());
        vo.put("readCount", a.getReadCount() == null ? 0 : a.getReadCount());
        vo.put("likeCount", a.getLikeCount() == null ? 0 : a.getLikeCount());
        vo.put("publishTime", a.getPublishTime());
        vo.put("createdAt", a.getCreatedAt());
        vo.put("updatedAt", a.getUpdatedAt());
        return vo;
    }

    private String activityNameOf(Long activityId) {
        if (activityId == null || activityRepository == null) return "";
        return activityRepository.findById(activityId).map(a -> a.getName()).orElse("");
    }

    private List<String> parseImageUrls(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return OM.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public Article getEntity(Long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(2001, "推文不存在"));
    }

    @Transactional
    public Article create(Long creatorId, ArticleRequest req) {
        return createDraft(creatorId, req, true);
    }

    /** Creates a personal working draft without assigning work or scheduling deadline reminders. */
    @Transactional
    public Article createPersonalDraft(Long creatorId, ArticleRequest req) {
        Long orgId = com.pams.common.OrgContext.get();
        if (creatorId == null || !creatorId.equals(req.getAuthorId()) || req.getDeadline() != null
                || !"REPORT".equals(req.getArticleType()) || orgId == null || req.getActivityId() == null) {
            throw new BizException(2004, "只允许保存本人负责的活动报道草稿");
        }
        activityRepository.findById(req.getActivityId()).filter(activity -> orgId.equals(activity.getOrgId())
                && activity.getCancelledAt()==null && activity.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                .orElseThrow(() -> new BizException(2001, "关联活动不可用"));
        return createDraft(creatorId, req, false);
    }

    private Article createDraft(Long creatorId, ArticleRequest req, boolean assign) {
        if (req.getAuthorId() == null) {
            throw new BizException(2004, "请指定推文负责人");
        }
        if (activityRepository != null && activityRepository.lockById(req.getActivityId())
                .filter(a -> a.getCancelledAt()==null && a.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED).isEmpty()) {
            throw new BizException(2001, "关联的活动不存在");
        }
        Article a = new Article();
        a.setStatus(Article.ArticleStatus.DRAFT);
        a.setAuthorId(req.getAuthorId());       // 负责人由创建者指定
        a.setActivityId(req.getActivityId());
        a.setDeadline(req.getDeadline());
        a.setReadCount(0);
        a.setLikeCount(0);
        apply(a, req);
        a.setDeleted(0);
        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());
        Article saved = repository.save(a);
        if (assign && eventPublisher != null) {
            eventPublisher.publishEvent(new ArticleAssignedEvent(
                    saved.getId(), saved.getActivityId(), saved.getTitle(), saved.getAuthorId(), creatorId));
        }
        return saved;
    }

    @Transactional
    public void update(Long id, ArticleRequest req, Long currentUserId, boolean leader) {
        Article a = getEntity(id);
        boolean deferred=lockParent(a);
        if (a.getStatus() != Article.ArticleStatus.DRAFT
                && a.getStatus() != Article.ArticleStatus.REJECTED) {
            throw new BizException(2003, "仅草稿或驳回状态的推文可编辑");
        }
        if (!leader && (a.getAuthorId() == null || !a.getAuthorId().equals(currentUserId))) {
            throw new BizException(2002, "无权编辑该推文");
        }
        if (deferred && ((req.getActivityId()!=null && !req.getActivityId().equals(a.getActivityId()))
                || (req.getAuthorId()!=null && !req.getAuthorId().equals(a.getAuthorId()))
                || (req.getDeadline()!=null && !req.getDeadline().equals(a.getDeadline()))))
            throw new BizException(409,"延期稿件请通过收尾清单移交或调整期限");
        if (req.getDeadline() != null) a.setDeadline(req.getDeadline());
        if (req.getAuthorId() != null && leader) a.setAuthorId(req.getAuthorId());
        if (req.getActivityId() != null && !req.getActivityId().equals(a.getActivityId()) && activityRepository != null) {
            activityRepository.lockById(req.getActivityId())
                    .filter(parent -> parent.getCancelledAt()==null && parent.getStatus()!=com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
                    .orElseThrow(() -> new BizException(409, "关联活动不可用"));
        }
        a.setActivityId(req.getActivityId() != null ? req.getActivityId() : a.getActivityId());
        apply(a, req);
        repository.save(a);
        if (reminders != null) reminders.reconcile("ARTICLE",a.getId(),LocalDateTime.now(com.pams.module.notification.service.PendingWorkService.ZONE));
    }

    @Transactional
    public void submit(Long id, Long currentUserId, boolean leader) {
        Article a = getEntity(id);
        lockParent(a);
        if (a.getStatus() != Article.ArticleStatus.DRAFT
                && a.getStatus() != Article.ArticleStatus.REJECTED) {
            throw new BizException(2005, "当前状态不可提交审核");
        }
        if (!leader && (a.getAuthorId() == null || !a.getAuthorId().equals(currentUserId))) {
            throw new BizException(2002, "无权提交该推文");
        }
        a.setStatus(Article.ArticleStatus.PENDING);
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new ArticleSubmittedEvent(
                    a.getId(), a.getActivityId(), a.getTitle(), currentUserId, a.getAuthorId()));
        }
    }

    @Transactional
    public void review(Long id, boolean approved, String comment, Long reviewerId, Long expectedRevision) {
        Article a = getEntity(id);
        lockParent(a);
        if (a.getAuthorId()==null) throw new BizException(409,"请先核对稿件作者");
        if (!ArticleReviewers.independent(a.getAuthorId(),reviewerId)) throw new BizException(403, "作者不能审核本人稿件");
        if (!approved && (comment == null || comment.isBlank())) throw new BizException(400, "退回必须填写意见");
        if (!java.util.Objects.equals(expectedRevision, a.getRevision())) throw new BizException(409, "稿件已变化，请重新查看");
        if (a.getStatus() != Article.ArticleStatus.PENDING) {
            throw new BizException(409, "仅待审核状态的推文可审核");
        }
        a.setStatus(approved ? Article.ArticleStatus.APPROVED : Article.ArticleStatus.REJECTED);
        a.setReviewerId(reviewerId);
        a.setReviewComment(comment);
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
        repository.flush();
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new ArticleReviewedEvent(
                    a.getId(), a.getActivityId(), a.getTitle(), approved, comment, a.getAuthorId(), reviewerId));
        }
    }

    @Transactional
    public void publish(Long id, PublishRequest req, Long currentUserId, boolean leader) {
        Article a = getEntity(id);
        lockParent(a);
        if (a.getStatus() != Article.ArticleStatus.APPROVED) {
            throw new BizException(2007, "仅审核通过（待发布）的推文可标记发布");
        }
        if (!leader && (a.getAuthorId() == null || !a.getAuthorId().equals(currentUserId))) {
            throw new BizException(2002, "无权发布该推文");
        }
        a.setStatus(Article.ArticleStatus.PUBLISHED);
        if (a.getActivityId()!=null && closureDb!=null)
            closureDb.update("UPDATE activity_closure_item SET revision=revision+1,updated_at=CURRENT_TIMESTAMP,status='DONE' WHERE org_id=? AND activity_id=? AND kind='ARTICLE' AND source_id=?",
                    a.getOrgId(),a.getActivityId(),id);
        a.setWxUrl(req.getWxUrl());
        a.setPublishTime(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
        if (reminders!=null) reminders.reconcile("ARTICLE",id,com.pams.common.BusinessTime.now());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new ArticlePublishedEvent(
                    a.getId(), a.getActivityId(), a.getTitle(), currentUserId));
        }
    }

    @Transactional
    public void updateStats(Long id, StatsRequest req, Long currentUserId, boolean leader) {
        Article a = getEntity(id);
        lockParent(a);
        if (a.getStatus() != Article.ArticleStatus.PUBLISHED) {
            throw new BizException(2008, "仅已发布的推文可更新阅读数据");
        }
        if (!leader && (a.getAuthorId() == null || !a.getAuthorId().equals(currentUserId))) {
            throw new BizException(2002, "无权更新该推文数据");
        }
        if (req.getReadCount() != null) a.setReadCount(req.getReadCount());
        if (req.getLikeCount() != null) a.setLikeCount(req.getLikeCount());
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
    }

    @Transactional
    public void delete(Long id, Long currentUserId, boolean leader) {
        Article a = getEntity(id);
        boolean deferred=lockParent(a);
        if (a.getStatus() != Article.ArticleStatus.DRAFT
                && a.getStatus() != Article.ArticleStatus.REJECTED) {
            throw new BizException(2009, "仅草稿或驳回状态的推文可删除");
        }
        if (!leader && (a.getAuthorId() == null || !a.getAuthorId().equals(currentUserId))) {
            throw new BizException(2002, "无权删除该推文");
        }
        if (deferred) throw new BizException(409,"延期稿件不得删除");
        a.setDeleted(1);
        a.setUpdatedAt(LocalDateTime.now());
        repository.save(a);
        if (reminders != null) reminders.reconcile("ARTICLE",a.getId(),LocalDateTime.now(com.pams.module.notification.service.PendingWorkService.ZONE));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate closureDb;

    private boolean lockParent(Article a) {
        if (a.getActivityId()==null || activityRepository==null) return false;
        var parent=activityRepository.lockById(a.getActivityId()).filter(row -> row.getCancelledAt()==null)
                .orElseThrow(() -> new BizException(409,"关联活动不可用"));
        boolean deferred=closureDb!=null && !closureDb.queryForList("""
                SELECT id FROM activity_closure_item WHERE org_id=? AND activity_id=? AND kind='ARTICLE'
                AND source_id=? AND status='DEFERRED' AND owner_id=?
                """,parent.getOrgId(),parent.getId(),a.getId(),a.getAuthorId()).isEmpty();
        if (!deferred && parent.getStatus()==com.pams.module.activity.entity.ActivityStatus.ARCHIVED)
            throw new BizException(409,"归档后仅可办理已登记的延期稿件");
        return deferred;
    }

    private void apply(Article a, ArticleRequest req) {
        a.setTitle(req.getTitle());
        a.setSummary(req.getSummary());
        a.setContent(req.getContent());
        a.setCoverUrl(req.getCoverUrl());
        if (req.getImageUrls() != null) {
            try {
                a.setImageUrls(OM.writeValueAsString(req.getImageUrls()));
            } catch (Exception e) {
                a.setImageUrls("[]");
            }
        }
        if (req.getArticleType() != null && !req.getArticleType().isBlank()) {
            a.setArticleType(Article.ArticleType.valueOf(req.getArticleType()));
        }
        a.setUpdatedAt(LocalDateTime.now());
    }
}
