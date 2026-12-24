import FormSurface, { FormSection } from '@/components/form/FormSurface'
import { useCallback, useEffect, useState } from 'react'
import {
  App,
  Button,
  Col,
  DatePicker,
  Empty,
  Form,
  Input,
  InputNumber,
  Popconfirm,
  Row,
  Select,
  Space,
  Spin,
  Tag,
  Typography,
} from 'antd'
import {
  AuditOutlined,
  BarChartOutlined,
  CheckOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  PlusOutlined,
  SendOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import dayjs, { type Dayjs } from 'dayjs'
import GlassCard from '@/components/glass/GlassCard'
import GlassModal from '@/components/glass/GlassModal'
import LongImageUpload from '@/components/glass/LongImageUpload'
import {
  listArticles,
  getArticle,
  createArticle,
  updateArticle,
  submitArticle,
  reviewArticle,
  publishArticle,
  updateArticleStats,
  deleteArticle,
  ARTICLE_STATUS_MAP,
  ARTICLE_TYPE_MAP,
  ARTICLE_TYPE_OPTIONS,
  type ArticleSave,
  type ArticleVO,
} from '@/api/article'
import { listUsers, type UserVO } from '@/api/user'
import { getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { useContentDraft } from '@/hooks/useContentDraft'
import type { ActivityVO } from '@/api/activity'

const ARTICLE_STATUS_COLOR: Record<string, string> = {
  DRAFT: 'default',
  PENDING: 'processing',
  APPROVED: 'gold',
  PUBLISHED: 'green',
  REJECTED: 'red',
}

interface ArticleFormValues {
  title: string
  summary?: string
  content?: string
  articleType: string
  authorId: number
  deadline: Dayjs
  imageUrls?: string[]
}

/** 长图上传通过共享组件回填文件下载地址。 */

export default function ActivityArticlesTab({
  activityId,
  activity,
}: {
  activityId: number
  activity?: ActivityVO
}) {
  const user = useAuthStore((s) => s.user)
  const { message, modal } = App.useApp()
  // 管理/审核权限对齐后端 @PreAuthorize("hasRole('MEDIA_LEADER') or hasAnyRole('TEACHER','DIRECTOR')")
  const permissions = activity?.cancelledAt ? [] : user?.permissions ?? []
  const canManage = permissions.includes('article:manage')
  const canOperate = (code: string, authorId: number | null) => permissions.includes(code) && (canManage || authorId === user?.id)

  const [articles, setArticles] = useState<ArticleVO[]>([])
  const [users, setUsers] = useState<UserVO[]>([])
  const [loading, setLoading] = useState(false)

  const [modalOpen, setModalOpen] = useState(false)
  const [reading, setReading] = useState<ArticleVO | null>(null)
  const focusedArticle = Number(new URLSearchParams(location.search).get('articleId'))
  useEffect(() => {
    if (!focusedArticle) return
    let active = true
    void getArticle(focusedArticle).then(article => {
      if (active && article.activityId === activityId) setReading(article)
    }).catch(() => {})
    return () => { active = false }
  }, [activityId, focusedArticle])
  const [editing, setEditing] = useState<ArticleVO | null>(null)
  const [saving, setSaving] = useState(false)
  const [imageUploading, setImageUploading] = useState(false)
  const [form] = Form.useForm<ArticleFormValues>()
  const canEditArticle = (record: ArticleVO) =>
    record.activityId === activityId && (record.status === 'DRAFT' || record.status === 'REJECTED') &&
    canOperate('article:edit', record.authorId)
  const draft = useContentDraft({
    path: `/activities/${activityId}?tab=articles`, open: modalOpen, form,
    canCreate: activity?.status !== 'ARCHIVED' && permissions.includes('article:create'),
    edit: { record: editing, canEdit: canEditArticle, load: getArticle },
    reopen: record => { setEditing(record); setModalOpen(true) },
  })
  const closeEditor = () => {
    draft.reset(true)
    setModalOpen(false)
  }
  const discardEditor = () => {
    if (saving) return
    if (!draft.hasChanges()) return closeEditor()
    modal.confirm({
      title: '放弃未保存的稿件修改？',
      okText: '放弃修改',
      cancelText: '继续编辑',
      onOk: closeEditor,
    })
  }

  const [reviewTarget, setReviewTarget] = useState<ArticleVO | null>(null)
  const [reviewing, setReviewing] = useState(false)
  const [reviewForm] = Form.useForm<{ comment?: string }>()

  const [publishTarget, setPublishTarget] = useState<ArticleVO | null>(null)
  const [publishing, setPublishing] = useState(false)
  const [publishForm] = Form.useForm<{ wxUrl: string }>()

  const [statsTarget, setStatsTarget] = useState<ArticleVO | null>(null)
  const [updating, setUpdating] = useState(false)
  const [statsForm] = Form.useForm<{ readCount: number; likeCount: number }>()

  // 长图大图预览
  const [previewTarget, setPreviewTarget] = useState<string | null>(null)

  const fetchList = useCallback(async () => {
    setLoading(true)
    try {
      const res = await listArticles({ activityId, page: 1, size: 1000 })
      setArticles(res.records ?? [])
    } catch {
      /* http 拦截已提示 */
    } finally {
      setLoading(false)
    }
  }, [activityId])

  useEffect(() => {
    fetchList()
  }, [fetchList])

  useEffect(() => {
    listUsers({ size: 1000 })
      .then((res) => setUsers(res.records ?? []))
      .catch(() => {
        /* http 拦截已提示（无权限时留空，仅显示 ID） */
      })
  }, [])

  const userNameOf = (id: number | null): string => {
    if (id == null) return '-'
    return users.find((u) => u.id === id)?.realName ?? `#${id}`
  }

  const isOverdue = (a: ArticleVO): boolean => {
    if (a.status === 'PUBLISHED' || !a.deadline) return false
    return dayjs(a.deadline).isBefore(dayjs())
  }

  const openCreate = () => {
    draft.reset()
    setEditing(null)
    setModalOpen(true)
  }

  const openEdit = (a: ArticleVO) => {
    draft.reset()
    setEditing(a)
    setModalOpen(true)
  }

  /** 快捷创建：预热默认活动开始前 3 天 / 报道默认结束后 2 天（负责人默认当前用户，可后续编辑改派） */
  const quickCreate = async (type: 'PREHEAT' | 'REPORT') => {
    if (!user?.id) {
      message.warning('用户信息未加载，请稍后再试')
      return
    }
    const base =
      type === 'PREHEAT'
        ? activity?.startDate
          ? dayjs(activity.startDate)
          : dayjs()
        : activity?.endDate
          ? dayjs(activity.endDate)
          : dayjs()
    const deadline = (
      type === 'PREHEAT' ? base.subtract(3, 'day') : base.add(2, 'day')
    ).format('YYYY-MM-DDTHH:mm:ss')
    const title = `${activity?.name ?? '活动'}${type === 'PREHEAT' ? '预热' : '报道'}推文`
    try {
      await createArticle({
        title,
        articleType: type,
        activityId,
        deadline,
        authorId: user?.id,
      })
      message.success(type === 'PREHEAT' ? '已创建预热推文' : '已创建报道推文')
      fetchList()
    } catch {
      /* http 拦截已提示 */
    }
  }

  const handleSave = async () => {
    if (imageUploading) return
    const session = getAuthSessionVersion()
    try {
      const values = await form.validateFields()
      if (session !== getAuthSessionVersion()) return
      setSaving(true)
      const payload: ArticleSave = {
        title: values.title.trim(),
        articleType: values.articleType,
        activityId,
        authorId: values.authorId,
        deadline: dayjs(values.deadline).format('YYYY-MM-DDTHH:mm:ss'),
        summary: values.summary?.trim() || undefined,
        content: values.content?.trim() || undefined,
        imageUrls: values.imageUrls ?? [],
      }
      if (editing) {
        await updateArticle(editing.id, payload)
        if (session !== getAuthSessionVersion()) return
        message.success('推文已更新')
      } else {
        await createArticle(payload)
        if (session !== getAuthSessionVersion()) return
        message.success('推文已创建')
      }
      closeEditor()
      fetchList()
    } catch {
      /* 校验失败或 http 拦截已提示 */
    } finally {
      setSaving(false)
    }
  }

  const handleSubmit = async (a: ArticleVO) => {
    try {
      await submitArticle(a.id)
      message.success('已提交审核')
      fetchList()
    } catch {
      /* http 拦截已提示 */
    }
  }

  const handleReview = async (approved: boolean) => {
    if (!reviewTarget) return
    let values: { comment?: string } = {}
    try {
      values = await reviewForm.validateFields()
    } catch {
      return
    }
    setReviewing(true)
    try {
      await reviewArticle(
        reviewTarget.id,
        approved,
        values.comment?.trim() || undefined,
      )
      message.success(approved ? '审核通过，待发布' : '已驳回')
      setReviewTarget(null)
      reviewForm.resetFields()
      fetchList()
    } catch {
      /* http 拦截已提示 */
    } finally {
      setReviewing(false)
    }
  }

  const handlePublish = async () => {
    if (!publishTarget) return
    let values: { wxUrl: string }
    try {
      values = await publishForm.validateFields()
    } catch {
      return
    }
    setPublishing(true)
    try {
      await publishArticle(publishTarget.id, { wxUrl: values.wxUrl.trim() })
      message.success('已标记发布')
      setPublishTarget(null)
      publishForm.resetFields()
      fetchList()
    } catch {
      /* http 拦截已提示 */
    } finally {
      setPublishing(false)
    }
  }

  const handleStats = async () => {
    if (!statsTarget) return
    let values: { readCount: number; likeCount: number }
    try {
      values = await statsForm.validateFields()
    } catch {
      return
    }
    setUpdating(true)
    try {
      await updateArticleStats(statsTarget.id, {
        readCount: values.readCount ?? 0,
        likeCount: values.likeCount ?? 0,
      })
      message.success('数据已更新')
      setStatsTarget(null)
      statsForm.resetFields()
      fetchList()
    } catch {
      /* http 拦截已提示 */
    } finally {
      setUpdating(false)
    }
  }

  const handleDelete = async (id: number) => {
    try {
      await deleteArticle(id)
      message.success('已删除')
      fetchList()
    } catch {
      /* http 拦截已提示 */
    }
  }

  const editorSurface = modalOpen ? (
    <FormSurface
      mode="drawer"
      description="先确定活动与负责人，再补充底稿、摘要和排版长图。"
      title={editing ? '编辑推文' : '新建推文'}
      open={modalOpen}
      onCancel={discardEditor}
      footer={
        <Space>
          <Button onClick={discardEditor}>
            取消
          </Button>
          <Button type="primary" loading={saving} disabled={imageUploading} onClick={handleSave}>
            保存
          </Button>
        </Space>
      }
    >
      {draft.notice && <p role="status">{draft.notice}</p>}
      <Form
        form={form}
        layout="vertical"
        preserve={false}
        key={editing ? `article-edit-${editing.id}` : 'article-create'}
        initialValues={{
          ...(editing
            ? {
                title: editing.title,
                articleType: editing.articleType,
                authorId: editing.authorId ?? undefined,
                deadline: editing.deadline
                  ? dayjs(editing.deadline)
                  : undefined,
                summary: editing.summary ?? undefined,
                content: editing.content ?? undefined,
                imageUrls: editing.imageUrls ?? [],
              }
            : { articleType: 'REPORT', deadline: dayjs().endOf('day') }),
          ...draft.fields,
        }}
      >
        <FormSection title="稿件信息">
          <Form.Item
            className="form-field-wide"
            name="title"
            label="标题"
            rules={[{ required: true, message: '请输入推文标题' }]}
          >
            <Input maxLength={150} placeholder="推文标题" />
          </Form.Item>
          <Form.Item
            name="articleType"
            label="类型"
            rules={[{ required: true, message: '请选择类型' }]}
          >
            <Select
              options={ARTICLE_TYPE_OPTIONS}
              placeholder="预热 / 报道 / 宣传视频"
            />
          </Form.Item>
          <Form.Item
            name="authorId"
            label="负责人"
            rules={[{ required: true, message: '请指定负责人' }]}
          >
            <Select
              showSearch
              optionFilterProp="label"
              options={users.map((u) => ({ value: u.id, label: u.realName }))}
              placeholder="选择负责人"
              disabled={!!editing && !canManage}
            />
          </Form.Item>
          <Form.Item
            name="deadline"
            label="截止时间"
            rules={[{ required: true, message: '请设置截止时间' }]}
          >
            <DatePicker showTime style={{ width: '100%' }} />
          </Form.Item>
        </FormSection>
        <FormSection title="摘要与底稿">
          <Form.Item name="summary" label="摘要">
            <Input.TextArea rows={3} maxLength={500} placeholder="一句话摘要" />
          </Form.Item>
          <Form.Item name="content" label="底稿（可选）">
            <Input.TextArea
              rows={6}
              maxLength={20000}
              placeholder="可选文字底稿，排版以长图截图为准"
            />
          </Form.Item>
        </FormSection>
        <FormSection title="排版长图">
          <Form.Item
            className="form-field-wide"
            name="imageUrls"
            label="长图截图"
          >
            <LongImageUpload onUploadingChange={setImageUploading} />
          </Form.Item>
        </FormSection>
      </Form>
    </FormSurface>
  ) : null

  const reviewSurface = reviewTarget ? (
    <FormSurface
      mode="drawer"
      description="查看完整稿件与长图，在下方填写审核意见。"
      title="审核推文"
      open={!!reviewTarget}
      onCancel={() => {
        setReviewTarget(null)
        reviewForm.resetFields()
      }}
      footer={
        <Space>
          <Button
            danger
            loading={reviewing}
            onClick={() => handleReview(false)}
          >
            驳回
          </Button>
          <Button
            type="primary"
            loading={reviewing}
            icon={<CheckOutlined />}
            onClick={() => handleReview(true)}
          >
            通过（待发布）
          </Button>
        </Space>
      }
    >
      {reviewTarget && (
        <>
          <Typography.Title level={5} style={{ marginTop: 0 }}>
            {reviewTarget.title}
          </Typography.Title>
          <Typography.Paragraph type="secondary">
            {reviewTarget.summary}
          </Typography.Paragraph>
          {reviewTarget.imageUrls?.map((u) => (
            <img
              key={u}
              src={u}
              alt="长图"
              style={{
                width: '100%',
                borderRadius: 8,
                marginBottom: 8,
                display: 'block',
              }}
            />
          ))}
          <div className="activity-article-body">{reviewTarget.content}</div>
          <Form form={reviewForm} layout="vertical" preserve={false}>
            <Form.Item name="comment" label="审核意见">
              <Input.TextArea
                rows={3}
                maxLength={500}
                placeholder="选填，驳回时建议填写原因"
              />
            </Form.Item>
          </Form>
        </>
      )}
    </FormSurface>
  ) : null

  return (
    <div className="activity-articles-pane">
      <header className="activity-panel-head">
        <div>
          <h2>活动推文</h2>
          <p>跟进预热、撰写、审核与发布</p>
        </div>
      </header>
      {!modalOpen && draft.notice && <p role="status">{draft.notice}</p>}
      <Space style={{ marginBottom: 16 }} wrap>
        {activity?.status !== 'ARCHIVED' && permissions.includes('article:create') && (
          <>
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新建推文
            </Button>
            <Button
              icon={<ThunderboltOutlined />}
              onClick={() => quickCreate('PREHEAT')}
            >
              快捷创建预热
            </Button>
            <Button
              icon={<ThunderboltOutlined />}
              onClick={() => quickCreate('REPORT')}
            >
              快捷创建报道
            </Button>
          </>
        )}
      </Space>

      <Spin spinning={loading}>
        {articles.length === 0 ? (
          <GlassCard style={{ padding: 40, textAlign: 'center' }}>
            <Empty description="该活动暂无推文任务，可点击「快捷创建预热」生成预热推文" />
          </GlassCard>
        ) : (
          <Row gutter={[16, 16]}>
            {articles.map((a) => (
              <Col key={a.id} xs={24} md={12} xl={8}>
                <GlassCard style={{ padding: 16, height: '100%' }}>
                  <div
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      gap: 8,
                      marginBottom: 8,
                    }}
                  >
                    <Typography.Text strong ellipsis style={{ flex: 1 }}>
                      {a.title}
                    </Typography.Text>
                    <Space size={4}>
                      <Tag color={ARTICLE_STATUS_COLOR[a.status] ?? 'default'}>
                        {ARTICLE_STATUS_MAP[a.status] ?? a.status}
                      </Tag>
                      <Tag>
                        {ARTICLE_TYPE_MAP[a.articleType] ?? a.articleType}
                      </Tag>
                    </Space>
                  </div>

                  <div
                    style={{
                      fontSize: 13,
                      color: 'var(--text-secondary)',
                      marginBottom: 8,
                    }}
                  >
                    负责人：{userNameOf(a.authorId)} · 截止：
                    <span
                      style={{
                        color: isOverdue(a) ? 'var(--danger)' : undefined,
                      }}
                    >
                      {a.deadline
                        ? dayjs(a.deadline).format('YYYY-MM-DD HH:mm')
                        : '-'}
                    </span>
                  </div>

                  {a.imageUrls?.length ? (
                    <div style={{ display: 'flex', gap: 8, marginBottom: 8 }}>
                      {a.imageUrls.map((u) => (
                        <img
                          key={u}
                          src={u}
                          alt="长图"
                          onClick={() => setPreviewTarget(u)}
                          style={{
                            maxWidth: 60,
                            maxHeight: 80,
                            objectFit: 'cover',
                            borderRadius: 4,
                            cursor: 'pointer',
                          }}
                        />
                      ))}
                    </div>
                  ) : null}

                  <div
                    style={{
                      fontSize: 13,
                      color: 'var(--text-secondary)',
                      marginBottom: 8,
                    }}
                  >
                    {a.wxUrl ? (
                      <a href={a.wxUrl} target="_blank" rel="noreferrer">
                        公众号链接
                      </a>
                    ) : (
                      '未发布链接'
                    )}
                    {' · 阅读 '}
                    {a.readCount ?? 0}
                    {' · 在看 '}
                    {a.likeCount ?? 0}
                  </div>

                  <Space size="small" wrap>
                    <Button
                      type="link"
                      size="small"
                      icon={<EyeOutlined />}
                      onClick={() => setReading(a)}
                    >
                      查看稿件
                    </Button>
                    {(a.status === 'DRAFT' || a.status === 'REJECTED') &&
                      (canManage || a.authorId === user?.id) && (
                        <>
                          {canOperate('article:edit',a.authorId) && (<Button
                            type="link"
                            size="small"
                            icon={<EditOutlined />}
                            onClick={() => openEdit(a)}
                          >
                            编辑
                          </Button>)}
                          {canOperate('article:submit',a.authorId) && (<Button
                            type="link"
                            size="small"
                            icon={<SendOutlined />}
                            onClick={() => handleSubmit(a)}
                          >
                            提交
                          </Button>)}
                          {activity?.status !== 'ARCHIVED' && canOperate('article:delete',a.authorId) && (<Popconfirm
                            title="确认删除该推文？"
                            onConfirm={() => handleDelete(a.id)}
                            okText="删除"
                            cancelText="取消"
                          >
                            <Button
                              type="link"
                              size="small"
                              danger
                              icon={<DeleteOutlined />}
                            >
                              删除
                            </Button>
                          </Popconfirm>)}
                        </>
                      )}
                    {a.status === 'PENDING' && permissions.includes('article:review') && (
                      <Button
                        type="link"
                        size="small"
                        icon={<AuditOutlined />}
                        onClick={() => setReviewTarget(a)}
                      >
                        审核
                      </Button>
                    )}
                    {a.status === 'APPROVED' &&
                      canOperate('article:publish',a.authorId) && (
                        <Button
                          type="link"
                          size="small"
                          icon={<SendOutlined />}
                          onClick={() => setPublishTarget(a)}
                        >
                          标记发布
                        </Button>
                      )}
                    {a.status === 'PUBLISHED' &&
                      canOperate('article:stats',a.authorId) && (
                        <Button
                          type="link"
                          size="small"
                          icon={<BarChartOutlined />}
                          onClick={() => setStatsTarget(a)}
                        >
                          更新数据
                        </Button>
                      )}
                  </Space>
                </GlassCard>
              </Col>
            ))}
          </Row>
        )}
      </Spin>

      {editorSurface}
      {reviewSurface}
      <FormSurface
        mode="drawer"
        className="activity-article-reader"
        title="查看稿件"
        description={reading?.title}
        open={!!reading}
        onCancel={() => setReading(null)}
        footer={
          <Space>
            <Button onClick={() => setReading(null)}>关闭</Button>
            {reading &&
              ['DRAFT', 'REJECTED'].includes(reading.status) &&
              canOperate('article:edit',reading.authorId) && (
                <Button
                  type="primary"
                  onClick={() => {
                    const selected = reading
                    setReading(null)
                    openEdit(selected)
                  }}
                >
                  编辑稿件
                </Button>
              )}
          </Space>
        }
      >
        {reading && (
          <article>
            <Space wrap>
              <Tag>{ARTICLE_STATUS_MAP[reading.status]}</Tag>
              <Tag>{ARTICLE_TYPE_MAP[reading.articleType]}</Tag>
            </Space>
            <h2>{reading.title}</h2>
            <dl className="activity-info-list">
              <dt>负责人</dt>
              <dd>{userNameOf(reading.authorId)}</dd>
              <dt>截止时间</dt>
              <dd>
                {reading.deadline
                  ? dayjs(reading.deadline).format('YYYY-MM-DD HH:mm')
                  : '未设置'}
              </dd>
            </dl>
            {reading.summary && (
              <p className="activity-article-summary">{reading.summary}</p>
            )}
            <div className="activity-article-body">
              {reading.content ||
                (!reading.imageUrls?.length ? '尚未填写稿件正文' : '')}
            </div>
            {reading.imageUrls?.map((url, i) => (
              <img
                key={url}
                src={url}
                alt={`稿件长图 ${i + 1}`}
                style={{ width: '100%', display: 'block', marginTop: 16 }}
              />
            ))}
            {reading.reviewComment && (
              <p className="activity-inline-note">
                审核意见：{reading.reviewComment}
              </p>
            )}
          </article>
        )}
      </FormSurface>

      {/* 审核（以长图为审核载体） */}

      {/* 标记发布 */}
      <FormSurface
        mode="drawer"
        title="标记发布"
        open={!!publishTarget}
        onCancel={() => {
          setPublishTarget(null)
          publishForm.resetFields()
        }}
        footer={
          <Space>
            <Button onClick={() => setPublishTarget(null)}>取消</Button>
            <Button type="primary" loading={publishing} onClick={handlePublish}>
              确认发布
            </Button>
          </Space>
        }
      >
        {publishTarget && (
          <>
            <Typography.Paragraph type="secondary">
              「{publishTarget.title}
              」已通过审核，填公众号发布链接后完成发布归档。
            </Typography.Paragraph>
            <Form form={publishForm} layout="vertical" preserve={false}>
              <Form.Item
                name="wxUrl"
                label="公众号链接"
                rules={[{ required: true, message: '请输入公众号链接' }]}
              >
                <Input
                  maxLength={500}
                  placeholder="https://mp.weixin.qq.com/s/..."
                />
              </Form.Item>
            </Form>
          </>
        )}
      </FormSurface>

      {/* 更新数据 */}
      <FormSurface
        mode="drawer"
        title="更新阅读数据"
        open={!!statsTarget}
        onCancel={() => {
          setStatsTarget(null)
          statsForm.resetFields()
        }}
        footer={
          <Space>
            <Button onClick={() => setStatsTarget(null)}>取消</Button>
            <Button type="primary" loading={updating} onClick={handleStats}>
              保存
            </Button>
          </Space>
        }
      >
        {statsTarget && (
          <Form
            form={statsForm}
            layout="vertical"
            preserve={false}
            initialValues={{
              readCount: statsTarget.readCount ?? 0,
              likeCount: statsTarget.likeCount ?? 0,
            }}
          >
            <Form.Item
              name="readCount"
              label="阅读量"
              rules={[{ required: true, message: '请输入阅读量' }]}
            >
              <InputNumber min={0} precision={0} style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item
              name="likeCount"
              label="在看数"
              rules={[{ required: true, message: '请输入在看数' }]}
            >
              <InputNumber min={0} precision={0} style={{ width: '100%' }} />
            </Form.Item>
          </Form>
        )}
      </FormSurface>

      {/* 长图大图预览 */}
      <GlassModal
        title="长图预览"
        open={!!previewTarget}
        onCancel={() => setPreviewTarget(null)}
        footer={<Button onClick={() => setPreviewTarget(null)}>关闭</Button>}
      >
        {previewTarget && (
          <img src={previewTarget} alt="长图预览" style={{ width: '100%' }} />
        )}
      </GlassModal>
    </div>
  )
}
