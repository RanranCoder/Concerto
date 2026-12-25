import FormSurface from '@/components/form/FormSurface'
import { FileMark } from '@/components/records/RecordsLayout'
import { RecordsNav } from '@/components/records/RecordsLayout'
import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  App,
  Button,
  Form,
  Input,
  Popconfirm,
  Select,
  Space,
  Tabs,
  Empty,
  Spin,
} from 'antd'
import {
  DeleteOutlined,
  DownloadOutlined,
  EyeOutlined,
  PlusOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import dayjs from 'dayjs'
import GlassCard from '@/components/glass/GlassCard'
import PageHeader from '@/components/glass/PageHeader'
import UploadFile from '@/components/glass/UploadFile'
import FilePreviewModal from '@/components/file/FilePreviewModal'
import { useHasPerm } from '@/components/glass/RequireRole'
import {
  createTemplate,
  deleteTemplate,
  listTemplates,
  TEMPLATE_CATEGORIES,
  TEMPLATE_CATEGORY_MAP,
  TEMPLATE_CATEGORY_OPTIONS,
  type TemplateVO,
} from '@/api/template'
import { getActivityDetail, listActivities, type ActivityVO } from '@/api/activity'
import FileDownloadButton from '@/components/file/FileDownloadButton'
import { listUsers, type UserVO } from '@/api/user'

interface TemplateFormValues {
  name: string
  category: string
  description?: string
}

export default function TemplateList() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const hasPerm = useHasPerm()
  const [all, setAll] = useState<TemplateVO[]>([])
  const [loading, setLoading] = useState(false)
  const [category, setCategory] = useState<string>()
  const [users, setUsers] = useState<UserVO[]>([])
  const [uploadOpen, setUploadOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  const [fileId, setFileId] = useState<number | null>(null)
  const [preview, setPreview] = useState<TemplateVO | null>(null)
  const [form] = Form.useForm<TemplateFormValues>()

  // 一次拉全量（模板数量级小），前端按分类筛选，Tabs 计数始终准确
  const fetchList = useCallback(() => {
    setLoading(true)
    listTemplates()
      .then((res) => setAll(res ?? []))
      .catch(() => {
        /* http 拦截已提示 */
      })
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    fetchList()
  }, [fetchList])

  const data = useMemo(
    () => (category ? all.filter((t) => t.category === category) : all),
    [all, category],
  )

  // 上传人姓名映射（createdBy → realName）
  useEffect(() => {
    listUsers({ size: 1000 })
      .then((res) => setUsers(res.records ?? []))
      .catch(() => {
        /* 干事可能无 /users 权限，显示 #id 兜底 */
      })
  }, [])

  const uploaderNameOf = (id: number | null): string => {
    if (id == null) return '-'
    return users.find((u) => u.id === id)?.realName ?? `#${id}`
  }

  const openUpload = () => {
    setFileId(null)
    form.resetFields()
    setUploadOpen(true)
  }

  const handleSave = async () => {
    const values = await form.validateFields()
    if (!fileId) {
      message.warning('请先上传模板文件')
      return
    }
    setSaving(true)
    try {
      await createTemplate({
        name: values.name.trim(),
        category: values.category,
        description: values.description?.trim() || null,
        fileId,
      })
      message.success('模板已添加')
      setUploadOpen(false)
      fetchList()
    } catch {
      /* 校验失败或 http 拦截已提示 */
    } finally {
      setSaving(false)
    }
  }

  const handleDelete = async (id: number) => {
    try {
      await deleteTemplate(id)
      message.success('已删除')
      fetchList()
    } catch {
      /* http 拦截已提示 */
    }
  }

  const [source, setSource] = useState<TemplateVO>()
  const [targets, setTargets] = useState<ActivityVO[]>([])
  const [searching, setSearching] = useState(false)
  const [keyword, setKeyword] = useState('')
  const [targetId, setTargetId] = useState<number>()
  useEffect(() => {
    if (!source) return
    let active = true
    setSearching(true)
    setTargets([])
    const timer = window.setTimeout(() => {
      listActivities({ keyword: keyword.trim(), size: 50, page: 1 })
        .then(result => { if (active) setTargets(result.records) })
        .catch(() => { if (active) message.error('活动加载失败，请重试') })
        .finally(() => { if (active) setSearching(false) })
    }, 200)
    return () => { active = false; window.clearTimeout(timer) }
  }, [keyword, source, message])

  const usePlan = async () => {
    if (!source || !targetId || saving) return
    setSaving(true)
    try {
      const { activity, plan } = await getActivityDetail(targetId)
      if (!plan?.canEdit || activity.cancelledAt || activity.status === 'ARCHIVED' ||
          plan.currentHidden || (plan.latest && plan.latest.status !== 'DRAFT')) {
        message.warning('该活动的策划书暂不可编辑，请选择其他活动')
        return
      }
      navigate(`/activities/${targetId}?tab=plan`, { state: { templateId: source.id } })
    } catch {
      // 请求错误由全局拦截器提示
    } finally {
      setSaving(false)
    }
  }

  const tabItems = TEMPLATE_CATEGORIES.map((c) => ({
    key: c,
    label: `${TEMPLATE_CATEGORY_MAP[c] ?? c}（${all.filter((t) => t.category === c).length}）`,
    children: null,
  }))

  return (
    <div className="records-page">
      <PageHeader
        title="模板库"
        extra={
          hasPerm('template:manage') && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openUpload}>
              上传模板
            </Button>
          )
        }
      />
      <RecordsNav section="archive" />

      {/* Tabs 的 nav 自带 16px 下外边距，卡片若也用 16 的下内边距，上下会不对称（16 上 / 32 下） */}
      <GlassCard style={{ padding: '16px 16px 0', marginBottom: 16 }}>
        <Tabs
          activeKey={category ?? 'ALL'}
          onChange={(key) => setCategory(key === 'ALL' ? undefined : key)}
          items={[{ key: 'ALL', label: '全部' }, ...tabItems]}
        />
      </GlassCard>

      <Spin spinning={loading}>
        {data.length ? (
          <div className="records-template-grid">
            {data.map((r) => (
              <GlassCard key={r.id} className="records-template">
                <FileMark name={r.originFilename || r.name} />
                <h3>{r.name}</h3>
                <p>
                  {TEMPLATE_CATEGORY_MAP[r.category] ?? r.category} /{' '}
                  {uploaderNameOf(r.createdBy)}
                </p>
                {r.description && <p>{r.description}</p>}
                <p>
                  {r.createdAt ? dayjs(r.createdAt).format('YYYY-MM-DD') : '—'}
                </p>
                <Space size="small" wrap>
                  {r.fileId && (
                    <>
                      <Button
                        type="link"
                        size="small"
                        icon={<EyeOutlined />}
                        onClick={() => setPreview(r)}
                      >
                        预览
                      </Button>
                      {r.category === 'PLAN' && hasPerm('activity:view') && hasPerm('plan:view') && (
                        <Button
                          type="primary"
                          size="small"
                          icon={<ThunderboltOutlined />}
                          onClick={() => { setSource(r); setKeyword(''); setTargetId(undefined) }}
                        >
                          使用模板
                        </Button>
                      )}
                      <FileDownloadButton
                        type="link"
                        size="small"
                        icon={<DownloadOutlined />}
                        fileId={r.fileId}
                        fileName={r.originFilename || r.name}
                      />
                    </>
                  )}
                  {hasPerm('template:manage') && (
                    <Popconfirm
                      title="确认删除该模板？"
                      okText="删除"
                      cancelText="取消"
                      onConfirm={() => handleDelete(r.id)}
                    >
                      <Button
                        danger
                        type="link"
                        size="small"
                        icon={<DeleteOutlined />}
                      >
                        删除
                      </Button>
                    </Popconfirm>
                  )}
                </Space>
              </GlassCard>
            ))}
          </div>
        ) : (
          <Empty description="暂无该分类模板，可上传组织常用模板" />
        )}
      </Spin>

      <FormSurface
        title="选择目标活动"
        open={!!source}
        okText="导入草稿"
        okButtonProps={{ disabled: !targetId }}
        confirmLoading={saving}
        onOk={usePlan}
        onCancel={() => { if (!saving) setSource(undefined) }}
      >
        <p>{source?.name}</p>
        <Select
          style={{ width: '100%' }}
          aria-label="目标活动"
          placeholder="搜索活动名称"
          disabled={saving}
          showSearch
          filterOption={false}
          loading={searching}
          value={targetId}
          onSearch={setKeyword}
          onChange={setTargetId}
          options={targets.map(a => ({
            value: a.id,
            label: [a.name, a.startDate].filter(Boolean).join(' · '),
            disabled: !!a.cancelledAt || a.status === 'ARCHIVED',
          }))}
        />
      </FormSurface>
      <FormSurface
        mode="drawer"
        title="上传模板"
        open={uploadOpen}
        onCancel={() => setUploadOpen(false)}
        footer={
          <Space>
            <Button onClick={() => setUploadOpen(false)}>取消</Button>
            <Button type="primary" loading={saving} onClick={handleSave}>
              保存
            </Button>
          </Space>
        }
      >
        <Form
          form={form}
          layout="vertical"
          preserve={false}
          initialValues={{ category: 'PLAN' }}
        >
          <Form.Item
            name="name"
            label="模板名称"
            rules={[{ required: true, message: '请输入模板名称' }]}
          >
            <Input maxLength={150} placeholder="如 党日活动策划书模板" />
          </Form.Item>
          <Form.Item
            name="category"
            label="分类"
            rules={[{ required: true, message: '请选择分类' }]}
          >
            <Select
              options={TEMPLATE_CATEGORY_OPTIONS}
              placeholder="策划书 / 座位表 / …"
            />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea
              rows={2}
              maxLength={500}
              placeholder="模板用途说明（可选）"
            />
          </Form.Item>
          <Form.Item label="文件" required>
            <UploadFile onUploadStart={() => setFileId(null)} onUploaded={setFileId} />
          </Form.Item>
        </Form>
      </FormSurface>

      {preview?.fileId != null && (
        <FilePreviewModal
          open
          onClose={() => setPreview(null)}
          fileId={preview.fileId}
          fileName={preview.originFilename || preview.name}
        />
      )}
    </div>
  )
}
