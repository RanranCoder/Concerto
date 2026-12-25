import { useSearchParams } from 'react-router-dom'
import ConfirmationSummary from './ConfirmationSummary'
import FormSurface from '@/components/form/FormSurface'
import { RecordsNav } from '@/components/records/RecordsLayout'
import { useCallback, useEffect, useState } from 'react'
import {
  App,
  Button,
  Checkbox,
  InputNumber,
  Select,
  Form,
  Input,
  Popconfirm,
  Space,
  Tag,
  Typography,
} from 'antd'
import type { TableColumnsType } from 'antd'
import { BellOutlined, DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import GlassModal from '@/components/glass/GlassModal'
import GlassTable from '@/components/glass/GlassTable'
import PageHeader from '@/components/glass/PageHeader'
import {
  createAnnouncement,
  deleteAnnouncement,
  listAnnouncements,
  listAnnouncementReadIds,
  markAnnouncementRead,
  announcementConfirmation,
  confirmAnnouncement,
  type AnnouncementVO,
} from '@/api/announcement'
import { listUsers, type UserVO } from '@/api/user'
import { getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { useContentDraft } from '@/hooks/useContentDraft'
import { useHasPerm } from '@/components/glass/RequireRole'

interface AnnouncementFormValues {
  activityId?: number
  title: string
  content: string
  important: boolean
  requireConfirmation: boolean
  audienceAll: boolean
  audienceUserIds?: number[]
}

export default function AnnouncementList() {
  const { message } = App.useApp()
  const user = useAuthStore((s) => s.user)
  const hasPerm = useHasPerm()
  // 发布/修改：notice:publish（V7 种子：部长级）；删除：notice:manage（仅 TEACHER/DIRECTOR）

  const [data, setData] = useState<AnnouncementVO[]>([])
  const [loading, setLoading] = useState(false)
  const [users, setUsers] = useState<UserVO[]>([])
  const [readIds, setReadIds] = useState<number[]>([])
  const [publishOpen, setPublishOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm<AnnouncementFormValues>()
  const draft = useContentDraft({
    path: '/archive/announcements', open: publishOpen, form, canCreate: hasPerm('notice:publish'),
    reopen: () => setPublishOpen(true),
  })
  const closePublish = () => {
    draft.reset(true)
    setPublishOpen(false)
  }
  const [detail, setDetail] = useState<AnnouncementVO | null>(null)
  const [confirmation, setConfirmation] = useState<{ version: number; confirmed_at: string | null } | null>(null)
  const [confirming, setConfirming] = useState(false)
  const audienceAll = Form.useWatch('audienceAll', form)
  useEffect(() => {
    let active = true
    setConfirmation(null)
    if (detail?.requireConfirmation) void announcementConfirmation(detail.id).then(rows => { if(active) setConfirmation(rows[0] ?? null) }).catch(() => {})
    return () => { active=false }
  }, [detail?.id, detail?.confirmationVersion, detail?.requireConfirmation])
  const [params] = useSearchParams()
  const targetId = Number(params.get('id')) || undefined
  useEffect(() => {
    if (targetId) setDetail(data.find(item => item.id === targetId) ?? null)
  }, [targetId, data])

  // 已读状态已落库（PRD-v5 F4），随账号走、跨设备一致；未登录兜底为空集合
  const loadReadIds = useCallback(() => {
    if (!user) {
      setReadIds([])
      return
    }
    listAnnouncementReadIds()
      .then((ids) => setReadIds(ids ?? []))
      .catch(() => setReadIds([]))
  }, [user])

  useEffect(() => {
    loadReadIds()
  }, [loadReadIds])

  const fetchList = useCallback(() => {
    setLoading(true)
    listAnnouncements()
      .then((res) => setData(res ?? []))
      .catch(() => {
        /* http 拦截已提示 */
      })
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    fetchList()
  }, [fetchList])

  // 发布人姓名映射（publisherId → realName）
  useEffect(() => {
    listUsers({ size: 1000 })
      .then((res) => setUsers(res.records ?? []))
      .catch(() => {
        /* 干事可能无 /users 权限，显示 #id 兜底 */
      })
  }, [])

  const publisherNameOf = (id: number | null): string => {
    if (id == null) return '-'
    return users.find((u) => u.id === id)?.realName ?? `#${id}`
  }

  const openPublish = () => {
    draft.reset()
    form.resetFields()
    form.setFieldsValue({ audienceAll: true, important: false, requireConfirmation: false })
    setPublishOpen(true)
  }

  const handlePublish = async () => {
    const session = getAuthSessionVersion()
    try {
      const values = await form.validateFields()
      if (session !== getAuthSessionVersion()) return
      setSaving(true)
      await createAnnouncement({
        title: values.title.trim(),
        activityId: values.activityId,
        content: values.content.trim(),
        important: values.important,
        requireConfirmation: values.requireConfirmation,
        audienceAll: values.audienceAll,
        audienceUserIds: values.audienceAll ? [] : values.audienceUserIds,
      })
      if (session !== getAuthSessionVersion()) return
      message.success('公告已发布')
      closePublish()
      fetchList()
    } catch {
      /* 校验失败或 http 拦截已提示 */
    } finally {
      setSaving(false)
    }
  }

  const handleRead = (a: AnnouncementVO) => {
    setDetail(a)
    if (!readIds.includes(a.id)) {
      setReadIds([...readIds, a.id])
      markAnnouncementRead(a.id).catch(() => {
        /* 后端标记失败不影响阅读，下次进入会重新拉取已读集合 */
      })
    }
  }

  const handleDelete = async (id: number) => {
    try {
      await deleteAnnouncement(id)
      message.success('已删除')
      fetchList()
    } catch {
      /* http 拦截已提示 */
    }
  }

  const columns: TableColumnsType<AnnouncementVO> = [
    {
      title: '标题',
      dataIndex: 'title',
      key: 'title',
      ellipsis: true,
      render: (t: string, r: AnnouncementVO) => (
        <Button
          type="link"
          style={{ padding: 0, height: 'auto', textAlign: 'left' }}
          onClick={() => handleRead(r)}
        >
          {readIds.includes(r.id) ? t : <b>{t}</b>}
        </Button>
      ),
    },
    {
      title: '发布人',
      key: 'publisher',
      width: 120,
      render: (_: unknown, r: AnnouncementVO) => publisherNameOf(r.publisherId),
    },
    {
      title: '发布时间',
      dataIndex: 'publishTime',
      key: 'publishTime',
      width: 170,
      align: 'right',
      onCell: () => ({ style: { fontVariantNumeric: 'tabular-nums' } }),
      render: (t: string | null) =>
        t ? dayjs(t).format('YYYY-MM-DD HH:mm') : '-',
    },
    {
      title: '状态',
      key: 'status',
      width: 100,
      render: (_: unknown, r: AnnouncementVO) =>
        readIds.includes(r.id) ? (
          <Tag>已读</Tag>
        ) : (
          <Tag color="processing">未读</Tag>
        ),
    },
    ...(hasPerm('notice:manage')
      ? [
          {
            title: '操作',
            key: 'action',
            align: 'right' as const,
            width: 100,
            render: (_: unknown, r: AnnouncementVO) => (
              <Popconfirm
                title="确认删除该公告？"
                description="删除后，成员将无法再查看这条公告。"
                onConfirm={() => handleDelete(r.id)}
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
              </Popconfirm>
            ),
          },
        ]
      : []),
  ]

  return (
    <div className="records-page">
      <PageHeader
        title="通知公告"
        help={{
          label: '公告权限说明',
          text: hasPerm('notice:publish') ? '公告的已读状态按账号保存。' : '你的账号没有发布权限。公告的已读状态按账号保存。',
        }}
        extra={
          hasPerm('notice:publish') ? (
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={openPublish}
            >
              发布公告
            </Button>
          ) : null
        }
      />
      <RecordsNav section="archive" />
      {!publishOpen && draft.notice && <p role="status">{draft.notice}</p>}

      <GlassTable<AnnouncementVO>
        scroll={{ x: 900 }}
        columns={columns}
        dataSource={data.map((r) => ({ ...r, key: r.id }))}
        rowKey="id"
        loading={loading}
        pagination={false}
        locale={{ emptyText: '暂无公告' }}
      />

      <FormSurface
        mode="drawer"
        description="填写公告标题与内容，发布后成员可在公告列表查看。"
        title="发布公告"
        open={publishOpen}
        onCancel={closePublish}
        footer={
          <Space>
            <Button onClick={closePublish}>取消</Button>
            <Button
              type="primary"
              icon={<BellOutlined />}
              loading={saving}
              onClick={handlePublish}
            >
              发布
            </Button>
          </Space>
        }
      >
        {draft.notice && <p role="status">{draft.notice}</p>}
        <Form form={form} layout="vertical" preserve={false} initialValues={{
          audienceAll: true, important: false, requireConfirmation: false, ...draft.fields,
        }}>
          <Form.Item
            name="title"
            label="标题"
            rules={[{ required: true, message: '请输入公告标题' }]}
          >
            <Input maxLength={150} placeholder="公告标题" />
          </Form.Item>
          <Form.Item
            name="content"
            label="内容"
            rules={[{ required: true, message: '请输入公告内容' }]}
          >
            <Input.TextArea
              rows={8}
              maxLength={5000}
              placeholder="公告正文（支持换行）"
            />
          </Form.Item>
          <Form.Item name="activityId" label="关联活动编号（可选）"><InputNumber min={1} precision={0} /></Form.Item>
          <Form.Item name="audienceAll" valuePropName="checked"><Checkbox>通知组织内所有可查看公告的账号</Checkbox></Form.Item>
          {!audienceAll && <Form.Item name="audienceUserIds" label="通知接收人" rules={[{ required: true, message: '请选择接收人' }]}>
            <Select mode="multiple" showSearch optionFilterProp="label" options={users.map(u => ({ value: u.id, label: `${u.realName} (${u.username})` }))} placeholder="选择账号" />
          </Form.Item>}
          <Typography.Paragraph type="secondary">这里选择通知接收人；公告正文仍按当前公告查看权限开放。</Typography.Paragraph>
          <Form.Item name="important" valuePropName="checked"><Checkbox>重要公告，启用即时提醒</Checkbox></Form.Item>
          <Form.Item name="requireConfirmation" valuePropName="checked"><Checkbox>要求接收人单独确认</Checkbox></Form.Item>
        </Form>
      </FormSurface>

      {/* 查看详情 */}
      <GlassModal
        title={detail?.title ?? '公告详情'}
        open={!!detail}
        onCancel={() => setDetail(null)}
        footer={<Space>{confirmation && (confirmation.confirmed_at ? <Tag color="success">已确认</Tag> :
          <Button type="primary" loading={confirming} onClick={async () => {
            if(!detail) return
            setConfirming(true)
            try { await confirmAnnouncement(detail.id, confirmation.version); setConfirmation({ ...confirmation, confirmed_at: new Date().toISOString() }); message.success('公告已确认') }
            catch { /* 保持未确认；接口拦截器会提示失败，用户可刷新公告后重试。 */ }
            finally { setConfirming(false) }
          }}>我已阅读并确认</Button>)}<Button onClick={() => setDetail(null)}>关闭</Button></Space>}
      >
        {detail && (
          <>
            {detail.requireConfirmation && hasPerm('notice:manage') && <ConfirmationSummary key={detail.id} id={detail.id} />}
            <div
              style={{
                marginBottom: 12,
                color: 'var(--text-secondary)',
                fontSize: 13,
              }}
            >
              {publisherNameOf(detail.publisherId)}
              {detail.publishTime
                ? ` · ${dayjs(detail.publishTime).format('YYYY-MM-DD HH:mm')}`
                : ''}
              {readIds.includes(detail.id) ? ' · 已读' : ' · 未读'}
            </div>
            <Typography.Paragraph
              style={{ whiteSpace: 'pre-wrap', marginBottom: 0 }}
            >
              {detail.content}
            </Typography.Paragraph>
          </>
        )}
      </GlassModal>
    </div>
  )
}
