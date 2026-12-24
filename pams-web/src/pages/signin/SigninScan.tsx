import { useEffect, useState } from 'react'
import { Alert, App, Button, Form, Input, InputNumber, Typography } from 'antd'
import { isAxiosError } from 'axios'
import { useNavigate, useParams } from 'react-router-dom'
import { getScanConfig, scanSignin, type ScanConfigVO } from '@/api/signin'
import { useAuthStore } from '@/stores/auth'

interface ScanFormValues {
  fields?: Array<{ value?: string | number | null }>
}

// 活动未配置核验字段时的默认表单：姓名（必填）+ 学号（选填）
const DEFAULT_FIELDS: Array<{ fieldName: string; fieldKey: string; required: boolean; fieldType: string }> = [
  { fieldName: '姓名', fieldKey: 'name', required: true, fieldType: 'TEXT' },
  { fieldName: '学号', fieldKey: 'studentNo', required: false, fieldType: 'TEXT' },
]

export default function SigninScan() {
  const { token } = useParams()
  return <SigninForm key={token} token={token} />
}

function SigninForm({ token }: { token?: string }) {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const account = useAuthStore((s) => s.token ? s.user : null)
  const [shift, setShift] = useState<number>()
  const [receipt, setReceipt] = useState('')
  const [done, setDone] = useState(false)
  const [retry, setRetry] = useState(false)
  const [saving, setSaving] = useState(false)
  const [config, setConfig] = useState<ScanConfigVO | null>(null)
  const [loadFailed, setLoadFailed] = useState(false)
  const [loginRequired, setLoginRequired] = useState(false)
  const [form] = Form.useForm<ScanFormValues>()

  const accountRequired = config?.accountRequired === true
  const needsLogin = loginRequired || (accountRequired && (!account || account.orgId !== config?.orgId))
  const configured = config?.fields.length ? config.fields : DEFAULT_FIELDS
  const fieldConfigs = accountRequired
    ? configured.filter(({ fieldName }) => fieldName !== '姓名' && fieldName !== '学号')
    : configured
  const noNameField = !accountRequired && !fieldConfigs.some(({ fieldName }) => fieldName === '姓名')

  useEffect(() => {
    if (!token) return
    let cancelled = false
    getScanConfig(token)
      .then((cfg) => {
        if (!cancelled) setConfig(cfg)
      })
      .catch(() => {
        if (!cancelled) setLoadFailed(true)
      })
    return () => {
      cancelled = true
    }
  }, [token])

  const handleSubmit = async (values: ScanFormValues) => {
    if (!token || !config || needsLogin || saving) return
    if (noNameField) {
      message.error('活动核验字段配置缺少「姓名」字段，请联系管理员在签到页的核验字段配置中补上「姓名」')
      return
    }
    setRetry(false)
    setSaving(true)
    try {
      const fields: Record<string, string> = {}
      for (const [index, { fieldName }] of fieldConfigs.entries()) {
        const value = String(values.fields?.[index]?.value ?? '').trim()
        if (value !== '') {
          fields[fieldName] = value
        }
      }
      const saved = await scanSignin({ token, fields, ...(config?.shifts ? {purpose: shift ? 'SHIFT' : 'ATTEND', scheduleId: shift} : {}) })
      setReceipt((saved?.scheduleId || shift ? '履职 · 班次 #' + (saved?.scheduleId ?? shift) : '活动到场') + (saved?.evidenceStatus === 'INVALID' ? ' · 凭证已失效' : accountRequired ? ' · 账号已核验' : ' · 访客自报'))
      setDone(true)
      message.success('签到成功')
    } catch (error) {
      if (isAxiosError(error) && !error.response) setRetry(true)
      if (isAxiosError<{ code?: number }>(error) && error.response?.data?.code === 2307) {
        setLoginRequired(true)
      }
    } finally {
      setSaving(false)
    }
  }

  // 按 fieldType 渲染表单项控件（TEXT→Input / NUMBER→InputNumber / PHONE→Input）
  const renderControl = (type: string) => {
    switch (type) {
      case 'NUMBER':
        return <InputNumber style={{ width: '100%' }} max={999999999999} placeholder="请输入" />
      case 'PHONE':
        return <Input maxLength={20} placeholder="请输入手机号" />
      default:
        return <Input maxLength={50} placeholder="请输入" />
    }
  }

  return (
    <div className="login-page">
      <div className="glass-card login-card">
        <Typography.Title level={3} style={{ textAlign: 'center', color: 'var(--text-primary)' }}>
          活动签到
        </Typography.Title>
        <Typography.Paragraph style={{ textAlign: 'center', color: 'var(--text-secondary)' }}>
          {config ? (accountRequired || loginRequired ? '正式考勤' : '访客签到 · 自报') : '扫码签到'}
        </Typography.Paragraph>
        {done ? (
          <div style={{ textAlign: 'center' }}>
            <div role="status" style={{ fontSize: 'var(--fs-symbol)', color: 'var(--brand-text)', marginBottom: 8 }}>✓ 签到成功</div>
            <p>{receipt}</p>
            <Button onClick={() => window.location.reload()}>继续</Button>
          </div>
        ) : loadFailed ? (
          <Alert type="error" showIcon message="无法读取签到配置，请重新扫码" />
        ) : config === null ? (
          <div role="status" style={{ textAlign: 'center', padding: '24px 0' }}>加载中…</div>
        ) : needsLogin ? (
          <>
            <Alert type="info" showIcon message="正式考勤需要登录活动所属组织的账号" style={{ marginBottom: 12 }} />
            <Button type="primary" htmlType="button" block onClick={() =>
              navigate('/login', { state: { signinToken: token, orgId: config.orgId } })
            }>
              {account ? '切换账号' : '登录后签到'}
            </Button>
          </>
        ) : (
          <Form form={form} layout="vertical" onFinish={handleSubmit}>
            {accountRequired && <Typography.Paragraph>以 {account?.realName} 的账号签到</Typography.Paragraph>}
            {config.shifts && <label>签到用途
              <select style={{width:'100%', minHeight:44}} disabled={saving} value={shift ?? ''} onChange={e=>setShift(Number(e.target.value)||undefined)}>
                <option value="">活动到场（不核销班次）</option>
                {config.shifts.map(s=><option key={s.id} value={s.id}>履职 #{s.id} · {s.date} {s.start}–{s.end}</option>)}
              </select>
            </label>}
            <p>错过签到请联系负责人在考勤明细补签。</p>
            {noNameField && (
              <Alert
                type="warning"
                showIcon
                style={{ marginBottom: 12 }}
                message="核验字段未配置「姓名」"
                description="该活动的核验字段缺少「姓名」，当前表单无法完成签到，请联系管理员在签到页的核验字段配置中补上「姓名」。"
              />
            )}
            {fieldConfigs.map(({ fieldName, fieldKey, required, fieldType }, index) => (
              <Form.Item key={fieldKey} name={['fields', index, 'value']} label={fieldName}
                rules={required ? [{ required: true, message: `请输入${fieldName}` }] : []}>
                {renderControl(fieldType || 'TEXT')}
              </Form.Item>
            ))}
            {retry && <Alert type="warning" message="网络中断，请保留当前用途重试。重复提交会返回原记录。" />}
            <Button type="primary" htmlType="submit" aria-label="签到" disabled={saving} loading={saving} block>
              签到
            </Button>
          </Form>
        )}
      </div>
    </div>
  )
}
