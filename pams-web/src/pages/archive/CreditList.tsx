import ExternalReceipts from './ExternalReceipts'
import { get, post } from '@/api/http'
import FormSurface, { FormSection } from '@/components/form/FormSurface'
import { RecordsNav } from '@/components/records/RecordsLayout'
import { useCallback, useEffect, useState } from 'react'
import {
  App,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Checkbox,
  Select,
  Space,
  Statistic,
} from 'antd'
import {

  PlusOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import dayjs from 'dayjs'
import GlassCard from '@/components/glass/GlassCard'
import GlassTable from '@/components/glass/GlassTable'
import PageHeader from '@/components/glass/PageHeader'
import { useHasPerm } from '@/components/glass/RequireRole'
import ActivityCreditModal from '@/components/credit/ActivityCreditModal'
import {
  createCredit,

  listCredits,
  CREDIT_BASIS_OPTIONS,
  type CreditVO,
} from '@/api/credit'
import { creditSources, type CreditSource } from '@/api/credit'

interface CreditFormValues {
  personName: string
  studentNo?: string
  activityId?: number
  project: string
  credit: number
  basis?: string
  remark?: string
}

export default function CreditList() {
  const { message } = App.useApp()

  const hasPerm = useHasPerm()
  const canAdd = hasPerm('quality:add')
  const canBatch = hasPerm('quality:activity_add')
  const [batch, setBatch] = useState<string>()
  const [data, setData] = useState<CreditVO[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)
  const [keyword, setKeyword] = useState('')
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(10)
  const [activities, setActivities] = useState<CreditSource[]>([])
  const [addOpen, setAddOpen] = useState(false)
  const [activityCreditOpen, setActivityCreditOpen] = useState(false)
  const [operation, setOperation] = useState<string>()
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm<CreditFormValues>()
  const [summaryCreditTotal, setSummaryCreditTotal] = useState<number>()
  const [summaryCount, setSummaryCount] = useState(0)

  const fetchList = useCallback(() => {
    setLoading(true)
    listCredits({ keyword: keyword || undefined, page, size })
      .then((res) => {
        setData((res.records ?? []).map((r) => ({ ...r, key: r.id })))
        setTotal(res.total)
      })
      .catch(() => {
        /* http 拦截已提示 */
      })
      .finally(() => setLoading(false))
  }, [keyword, page, size])

  useEffect(() => {
    fetchList()
  }, [fetchList])

  // 关联活动名映射（activityId → name）
  useEffect(() => {
    if (canAdd || canBatch) void creditSources().then(setActivities)
  }, [canAdd, canBatch])

  const refreshSummary = useCallback(() => {
    void get<{ entries: number; points: number }>('/credits/summary', { keyword })
      .then(result => {
        setSummaryCount(result.entries)
        setSummaryCreditTotal(result.points)
      })
  }, [keyword])

  useEffect(() => { refreshSummary() }, [refreshSummary])

  const activityNameOf = (id: number | null): string => {
    if (id == null) return '-'
    return activities.find((a) => a.id === id)?.name ?? `#${id}`
  }

  const openAdd = () => {
    setOperation(crypto.randomUUID())
    form.resetFields()
    setAddOpen(true)
  }

  const handleSave = async () => {
    const values = await form.validateFields()
    setSaving(true)
    try {
      await createCredit({
        operationId: operation,
        personName: values.personName.trim(),
        studentNo: values.studentNo?.trim() || null,
        activityId: values.activityId ?? null,
        project: values.project.trim(),
        credit: values.credit,
        basis: values.basis || null,
        remark: values.remark?.trim() || null,
      })
      message.success('加分记录已添加')
      setAddOpen(false)
      setPage(1)
      fetchList()
      refreshSummary()
    } catch {
      /* 校验失败或 http 拦截已提示 */
    } finally {
      setSaving(false)
    }
  }

  const columns = [
    { title: '姓名', dataIndex: 'personName', key: 'personName', width: 110 },
    {
      title: '学号',
      dataIndex: 'studentNo',
      key: 'studentNo',
      width: 130,
      render: (v: string) => v || '-',
    },
    { title: '项目', dataIndex: 'project', key: 'project', ellipsis: true },
    {
      title: '分值',
      dataIndex: 'credit',
      key: 'credit',
      width: 90,
      align: 'right' as const,
      onCell: () => ({ style: { fontVariantNumeric: 'tabular-nums' } }),
      render: (v: number) => v.toFixed(2),
    },
    {
      title: '依据',
      dataIndex: 'basis',
      key: 'basis',
      width: 90,
      render: (v: string) =>
        v === 'PARTICIPATE' ? '参与' : v === 'ANSWER' ? '答题' : v || '-',
    },
    {
      title: '关联活动',
      key: 'activity',
      width: 150,
      ellipsis: true,
      render: (_: unknown, r: CreditVO) => activityNameOf(r.activityId),
    },
    {
      title: '时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 170,
      render: (t: string) => (t ? dayjs(t).format('YYYY-MM-DD HH:mm') : '-'),
    },
    {
      title: '操作',
      key: 'action',
      align: 'right' as const,
      width: 104,
      render: (_: unknown, r: CreditVO) => hasPerm('quality:view') &&
        <Button type="link" onClick={() => setBatch(r.batchId ?? 'single-' + r.id)}>批次详情</Button>,
    },
  ]

  return (
    <div className="records-page">
      <PageHeader
        title="素拓加分"
        extra={
          canAdd || canBatch ? (
            <Space>
              {canBatch && <Button
                icon={<ThunderboltOutlined />}
                onClick={() => setActivityCreditOpen(true)}
              >
                活动加分
              </Button>}
              {canAdd && <Button type="primary" icon={<PlusOutlined />} onClick={openAdd}>
                新增加分
              </Button>}
            </Space>
          ) : null
        }
      />
      <RecordsNav section="archive" />
      {hasPerm('quality:view') && <Input.Search style={{ maxWidth: 420 }} placeholder="按批次号查原账及已冲正明细"
        enterButton="查回执" onSearch={value => { if (value.trim()) setBatch(value.trim()) }} />}

      {batch && <Receipt batch={batch} close={() => setBatch(undefined)}
        refresh={() => { fetchList(); refreshSummary() }} />}
      <ActivityCreditModal
        open={activityCreditOpen}
        onClose={() => setActivityCreditOpen(false)}
        onSuccess={() => {
          fetchList()
          refreshSummary()
        }}
      />

      <GlassCard
        className="records-toolbar"
        style={{ padding: 16, marginBottom: 16 }}
      >
        <Space size="large" wrap>
          <Statistic title="总加分人次" value={summaryCount} suffix="人次" />
          <Statistic title="总分值" value={summaryCreditTotal} precision={2} />
          <span style={{ color: 'var(--text-secondary)', fontSize: 13 }}>
            汇总按当前搜索条件（忽略分页）
          </span>
        </Space>
      </GlassCard>

      <GlassCard
        className="records-toolbar"
        style={{ padding: 16, marginBottom: 16 }}
      >
        <Input.Search
          placeholder="搜索姓名 / 学号 / 项目"
          allowClear
          style={{ width: 260 }}
          onSearch={(v) => {
            setKeyword(v)
            setPage(1)
          }}
        />
      </GlassCard>

      <GlassTable<CreditVO>
        scroll={{ x: 900 }}
        columns={columns}
        dataSource={data}
        rowKey="id"
        loading={loading}
        pagination={{
          current: page,
          pageSize: size,
          total,
          showSizeChanger: true,
          showTotal: (t) => `共 ${t} 条`,
          onChange: (p, s) => {
            setPage(p)
            setSize(s)
          },
        }}
      />

      <FormSurface
        mode="drawer"
        description="选择加分对象，填写项目、分值与依据。"
        title="新增加分"
        open={addOpen}
        onCancel={() => setAddOpen(false)}
        footer={
          <Space>
            <Button onClick={() => setAddOpen(false)}>取消</Button>
            <Button type="primary" loading={saving} onClick={handleSave}>
              保存
            </Button>
          </Space>
        }
      >
        <Form form={form} layout="vertical" preserve={false}>
          <FormSection title="加分对象">
            <Form.Item
              name="personName"
              label="姓名"
              rules={[{ required: true, message: '请输入姓名' }]}
            >
              <Input maxLength={50} placeholder="素拓加分对象姓名" />
            </Form.Item>
            <Form.Item name="studentNo" label="学号" rules={[{ required: true, whitespace: true }]}>
              <Input maxLength={20} placeholder="用于核对账号" />
            </Form.Item>
          </FormSection>
          <FormSection title="项目与分值">
            <Form.Item name="activityId" label="关联活动">
              <Select
                allowClear
                showSearch
                optionFilterProp="label"
                options={activities.map((a) => ({
                  value: a.id,
                  label: a.name,
                }))}
                placeholder="选填"
              />
            </Form.Item>
            <Form.Item
              name="project"
              label="加分项目"
              rules={[{ required: true, message: '请输入加分项目' }]}
            >
              <Input maxLength={100} placeholder="如 党日活动参与加分" />
            </Form.Item>
            <Form.Item
              name="credit"
              label="分值"
              rules={[{ required: true, message: '请输入分值' }]}
            >
              <InputNumber
                min={0}
                max={99.99}
                precision={2}
                step={0.5}
                style={{ width: '100%' }}
                placeholder="0 ~ 99.99"
              />
            </Form.Item>
            <Form.Item name="basis" label="依据">
              <Select
                allowClear
                options={CREDIT_BASIS_OPTIONS}
                placeholder="参与 / 答题（选填）"
              />
            </Form.Item>
            <Form.Item name="remark" label="备注">
              <Input.TextArea rows={2} maxLength={200} placeholder="选填" />
            </Form.Item>
          </FormSection>
        </Form>
      </FormSurface>
    </div>
  )
}

interface Entry {
  id: number
  person_name: string
  credit: number
  project: string
  record_by: number
  entry_status: string
  reason?: string
  actor_id?: number
}

function Receipt({ batch, close, refresh }: { batch: string; close: () => void; refresh: () => void }) {
  const can = useHasPerm()
  const [rows, setRows] = useState<Entry[]>([])
  const [selected, select] = useState<number[]>([])
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [operationId, setOperation] = useState(() => crypto.randomUUID())
  const url = '/credits/batches/' + encodeURIComponent(batch)
  useEffect(() => { void get<Entry[]>(url).then(setRows).catch(close) }, [url])
  const total = rows.reduce((sum, r) => sum + (selected.includes(r.id) ? Number(r.credit) : 0), 0)
  async function reverse() {
    if (busy) return
    setBusy(true)
    try {
      await post(url + '/reversals', { recordIds: selected, reason, operationId })
      refresh()
      setRows(await get<Entry[]>(url))
      select([])
      setReason('')
      setOperation(crypto.randomUUID())
    } finally { setBusy(false) }
  }
  function download() {
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([JSON.stringify({ batch, rows }, null, 2)], { type: 'application/json' }))
    a.download = 'credit-' + batch + '.json'
    a.click()
    URL.revokeObjectURL(a.href)
  }
  return <Modal open title="批次详情" onCancel={close} onOk={reverse} confirmLoading={busy}
    okText="确认冲正" okButtonProps={{ disabled: !selected.length || !reason.trim() }}>
    <p>{batch}</p>
    {rows.map(r => <div key={r.id}>
      <Checkbox disabled={busy || !can('quality:reverse') || r.entry_status !== 'ACTIVE'}
        checked={selected.includes(r.id)} onChange={e => select(e.target.checked ? [...selected, r.id] : selected.filter(id => id !== r.id))}>
        #{r.id} {r.person_name} · {r.project} {r.credit} 分 · 经办人 #{r.record_by}
        {r.reason && ` · 已冲正（#${r.actor_id}）${r.reason}`}
      </Checkbox>
    </div>)}
    {can('quality:reverse') && <>
      <p>将冲正 {selected.length} 笔，合计扣回 {total.toFixed(2)} 分。原始明细保留。</p>
      <Input.TextArea placeholder="冲正原因" maxLength={500} value={reason} onChange={e => setReason(e.target.value)} />
    </>}
    <Button type="link" onClick={download} disabled={!rows.length}>下载明细</Button>
    {can('quality:activity_add') && !batch.startsWith('single-') && <ExternalReceipts key={batch} batch={batch} />}
  </Modal>
}
