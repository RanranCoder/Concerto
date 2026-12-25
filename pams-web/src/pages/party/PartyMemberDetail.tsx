import { post } from '@/api/http'
import FormSurface from '@/components/form/FormSurface'
import { useCallback, useEffect, useState } from 'react'
import {
  App,
  Button,
  DatePicker,
  Descriptions,
  Empty,
  Form,
  Input,
  Select,
  Space,
  Spin,
  Tabs,
  Tag,
  Timeline,
} from 'antd'
import type { Dayjs } from 'dayjs'
import { ArrowLeftOutlined } from '@ant-design/icons'
import { useNavigate, useParams } from 'react-router-dom'
import dayjs from 'dayjs'
import GlassCard from '@/components/glass/GlassCard'
import PageHeader from '@/components/glass/PageHeader'
import StatusTag from '@/components/glass/StatusTag'
import { useAuthStore } from '@/stores/auth'
import { useOrgStore } from '@/stores/org'
import YouthPartyReceipts from '@/pages/packs/YouthPartyReceipts'
import {
  getPartyMember,
  listStages,
  STAGE_LABEL_MAP,
  PARTY_STAGES,
  changeStage,
  type PartyMemberVO,
  type PartyStageVO,
} from '@/api/party'
import {
  InvestigationPanel,
  RegisterPanel,
  TransferPanel,
} from './PartyRecordPanels'

const dash = (v: unknown) =>
  v == null || (typeof v === 'string' && !v.trim()) ? '-' : String(v)

export default function PartyMemberDetail() {
  const { id } = useParams()
  const memberId = Number(id)
  const navigate = useNavigate()
  const user = useAuthStore((s) => s.user)
  const isMinisterOrAbove = (user?.permissions ?? []).includes('party:manage')
  const youthEnabled = useOrgStore(s => s.enabledPacks.includes('youth'))
  const canReadYouthReceipts = isMinisterOrAbove && youthEnabled && !!user?.permissions.includes('youth:view')
  const { message } = App.useApp()
  const [stageOpen, setStageOpen] = useState(false)
  const [correction, setCorrection] = useState<{ id: number; label: string }>()
  const [reason, setReason] = useState('')
  const [saving, setSaving] = useState(false)
  const [stageForm] = Form.useForm<{
    stage: string
    issueNo?: string
    date: Dayjs
    remark?: string
  }>()

  const [member, setMember] = useState<PartyMemberVO | null>(null)
  const [stages, setStages] = useState<PartyStageVO[]>([])
  const [loading, setLoading] = useState(false)

  const fetchDetail = useCallback(async () => {
    if (!memberId) return
    setLoading(true)
    try {
      const [m, s] = await Promise.all([
        getPartyMember(memberId),
        listStages(memberId),
      ])
      setMember(m)
      setStages(s ?? [])
    } catch {
      /* http 拦截已提示 */
    } finally {
      setLoading(false)
    }
  }, [memberId])

  useEffect(() => {
    fetchDetail()
  }, [fetchDetail])

  const basicItems = member
    ? [
        { key: 'name', label: '姓名', children: member.name || '-' },
        { key: 'gender', label: '性别', children: dash(member.gender) },
        { key: 'nation', label: '民族', children: dash(member.nation) },
        { key: 'className', label: '班级', children: dash(member.className) },
        {
          key: 'branchName',
          label: '所在党支部',
          children: dash(member.branchName),
        },
        { key: 'college', label: '学院', children: dash(member.college) },
        {
          key: 'politicalStatus',
          label: '政治面貌',
          children: member.politicalStatus ? (
            <StatusTag status={member.politicalStatus} />
          ) : (
            '-'
          ),
        },
        { key: 'studentNo', label: '学号', children: dash(member.studentNo) },
        {
          key: 'birthDate',
          label: '出生日期',
          children: dash(member.birthDate),
        },
        {
          key: 'nativePlace',
          label: '籍贯',
          children: dash(member.nativePlace),
        },
        { key: 'education', label: '学历', children: dash(member.education) },
        // 敏感字段：仅部长及以上可见
        ...(isMinisterOrAbove
          ? [
              {
                key: 'idCard',
                label: '身份证号',
                children: dash(member.idCard),
              },
              { key: 'phone', label: '联系电话', children: dash(member.phone) },
              {
                key: 'homeAddress',
                label: '家庭地址',
                children: dash(member.homeAddress),
              },
            ]
          : []),
      ]
    : []

  const timelineItems = stages.length
    ? stages.map((s) => ({
        key: s.id,
        color: 'var(--brand-text)',
        children: (
          <div>
            <div style={{ fontWeight: 'calc(600 - var(--font-weight-compensation))', color: 'var(--text-primary)' }}>
              {STAGE_LABEL_MAP[s.stage] ?? s.stage}
              {s.issueNo ? (
                <Tag style={{ marginLeft: 8 }}>第 {s.issueNo} 期</Tag>
              ) : null}
              {s.status === 'CURRENT' ? (
                <Tag color="blue" style={{ marginLeft: 4 }}>
                  当前
                </Tag>
              ) : null}
            </div>
            <div
              style={{
                color: 'var(--text-secondary)',
                fontSize: 13,
                marginTop: 2,
              }}
            >
              {s.startDate
                ? `${s.startDate}${s.endDate ? ` ~ ${s.endDate}` : ''}`
                : s.createdAt
                  ? dayjs(s.createdAt).format('YYYY-MM-DD')
                  : ''}
            </div>
            {s.remark ? (
              <div style={{ color: 'var(--text-secondary)', marginTop: 4 }}>
                {s.remark}
              </div>
            ) : null}
          </div>
        ),
      }))
    : []

  const recordTabs = [
    {
      key: 'history',
      label: '发展历程',
      children: timelineItems.length ? (
        <Timeline items={timelineItems} />
      ) : (
        <Empty description="暂无流转记录" />
      ),
    },
    {
      key: 'investigation',
      label: '函调',
      children: <InvestigationPanel memberId={memberId} />,
    },
    {
      key: 'register',
      label: '登记',
      children: <RegisterPanel memberId={memberId} />,
    },
    {
      key: 'transfer',
      label: '转移',
      children: <TransferPanel memberId={memberId} />,
    },
    ...(canReadYouthReceipts ? [{ key: 'youth-receipts', label: '推优材料', children: <YouthPartyReceipts memberId={memberId} /> }] : []),
  ]

  const visibleTabs = recordTabs.filter(tab =>
    tab.key === 'investigation' ? user?.permissions.includes('party:letter') :
    tab.key === 'transfer' ? user?.permissions.includes('party:entry') :
    tab.key === 'history' || isMinisterOrAbove)
  const initialTab = new URLSearchParams(window.location.search).get('tab')
  const currentStage =
    PARTY_STAGES.find((s) => s.label === member?.politicalStatus)?.value ??
    stages.find((s) => s.status === 'CURRENT')?.stage
  const lastRecordedStage = Math.max(
    -1,
    ...stages.map((h) => PARTY_STAGES.findIndex((s) => s.value === h.stage)),
  )
  const saveStage = async () => {
    const values = await stageForm.validateFields()
    setSaving(true)
    try {
      await changeStage(memberId, {
        stage: values.stage,
        issueNo: values.issueNo,
        startDate: values.date.format('YYYY-MM-DD'),
        remark: values.remark?.trim() || undefined,
      })
      message.success('发展阶段已记录')
      setStageOpen(false)
      await fetchDetail()
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="records-page">
      <Button
        className="records-back"
        type="text"
        icon={<ArrowLeftOutlined />}
        onClick={() => navigate('/party/members')}
      >
        返回发展台账
      </Button>
      <PageHeader
        title={member ? member.name : '成员详情'}
        description={
          member
            ? `${dash(member.studentNo)} / ${dash(member.className)} / ${dash(member.branchName)}`
            : '加载中…'
        }
        extra={
          <Space wrap>
            {member?.politicalStatus && (
              <StatusTag status={member.politicalStatus} />
            )}
            {isMinisterOrAbove && member && (
              <Button
                type="primary"
                disabled={lastRecordedStage === PARTY_STAGES.length - 1}
                onClick={() => {
                  stageForm.resetFields()
                  setStageOpen(true)
                }}
              >
                记录阶段流转
              </Button>
            )}
          </Space>
        }
      />
      <Spin spinning={loading}>
        {stages.filter(s => s.status === 'CURRENT').length > 1 && <p role="alert">当前阶段冲突，请先核对历史。</p>}
        {isMinisterOrAbove && user?.permissions.includes('party:stage_correct') &&
          stages.filter(s => s.status === 'CURRENT').length === 1 && stages.map(s =>
            s.status === 'CURRENT' && member?.politicalStatus !== STAGE_LABEL_MAP[s.stage] &&
            <Button key={s.id} onClick={() => {
              setReason('')
              setCorrection({ id: s.id, label: STAGE_LABEL_MAP[s.stage] })
            }}>核对档案身份</Button>)}
        <FormSurface
          title={`更正为「${correction?.label}」`}
          open={!!correction}
          okText="确认更正"
          confirmLoading={saving}
          okButtonProps={{ disabled: !reason.trim() }}
          onCancel={() => { if (!saving) setCorrection(undefined) }}
          onOk={async () => {
            if (!correction || saving || !reason.trim()) return
            setSaving(true)
            try {
              await post(`/party/members/${memberId}/stage-correction`, { stageId: correction.id, reason: reason.trim() })
              setCorrection(undefined)
              await fetchDetail()
            } catch {
              // 保留核对原因，接口错误由拦截器提示
            } finally {
              setSaving(false)
            }
          }}
        >
          <Input.TextArea aria-label="核对原因" placeholder="核对原因" value={reason} onChange={e => setReason(e.target.value)} />
        </FormSurface>
        <div className="records-stage-strip" aria-label="发展阶段">
          {PARTY_STAGES.map((s) => (
            <div
              key={s.value}
              className={
                s.value === currentStage
                  ? 'current'
                  : stages.some((h) => h.stage === s.value)
                    ? 'complete'
                    : ''
              }
            >
              <small>
                {s.value === currentStage
                  ? '当前阶段'
                  : stages.some((h) => h.stage === s.value)
                    ? '已记录'
                    : '未记录'}
              </small>
              {s.label}
            </div>
          ))}
        </div>
        <div className="records-two">
          <GlassCard className="records-panel records-records-panel">
            <Tabs
              items={visibleTabs}
              defaultActiveKey={visibleTabs.find(tab => tab.key === initialTab)?.key}
            />
          </GlassCard>
          <GlassCard className="records-panel">
            <h3>基本资料</h3>
            <Descriptions
              column={{ xs: 1, sm: 2 }}
              layout="vertical"
              size="small"
              items={basicItems}
            />
            {member?.remark ? (
              <div style={{ marginTop: 12 }}>
                <div
                  style={{
                    fontSize: 14,
                    fontWeight: 'calc(600 - var(--font-weight-compensation))',
                    color: 'var(--brand-text)',
                    marginBottom: 8,
                  }}
                >
                  备注
                </div>
                <div
                  style={{
                    whiteSpace: 'pre-wrap',
                    color: 'var(--text-primary)',
                    lineHeight: 1.8,
                  }}
                >
                  {member.remark}
                </div>
              </div>
            ) : null}
          </GlassCard>
        </div>
      </Spin>
      <FormSurface
        mode="dialog"
        title="记录阶段流转"
        open={stageOpen}
        onCancel={() => setStageOpen(false)}
        footer={
          <Space>
            <Button onClick={() => setStageOpen(false)}>取消</Button>
            <Button type="primary" loading={saving} onClick={saveStage}>
              确认记录
            </Button>
          </Space>
        }
      >
        <Form
          form={stageForm}
          layout="vertical"
          preserve={false}
          initialValues={{
            stage:
              lastRecordedStage >= 0
                ? PARTY_STAGES[lastRecordedStage + 1]?.value
                : currentStage,
            date: dayjs(),
          }}
        >
          <Form.Item
            name="stage"
            label="发展阶段"
            rules={[{ required: true, message: '请选择阶段' }]}
          >
            <Select
              options={PARTY_STAGES.map((s, i) => ({
                ...s,
                disabled: lastRecordedStage >= 0 && i !== lastRecordedStage + 1,
              }))}
            />
          </Form.Item>
          <Form.Item
            name="date"
            label="记录日期"
            rules={[{ required: true, message: '请选择日期' }]}
          >
            <DatePicker style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="issueNo" label="期次">
            <Input maxLength={20} />
          </Form.Item>
          <Form.Item name="remark" label="流转说明">
            <Input.TextArea rows={3} maxLength={200} />
          </Form.Item>
        </Form>
      </FormSurface>
    </div>
  )
}
