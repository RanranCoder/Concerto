import { useEffect, useState } from 'react'
import { App, Button, Checkbox, Empty, Form, Input, InputNumber, Modal, Select } from 'antd'
import { creditSources, type CreditSource } from '@/api/credit'
import { activityBatchCredit, previewBatch, type BatchPreview, type BatchRequest } from '@/api/credit'

interface Props {
  open: boolean
  onClose: () => void
  onSuccess?: () => void
}

export default function ActivityCreditModal({ open, onClose, onSuccess }: Props) {
  const { message } = App.useApp()
  const [form] = Form.useForm<BatchRequest>()
  const [activities, setActivities] = useState<CreditSource[]>([])
  const [snapshot, setSnapshot] = useState<BatchPreview>()
  const [request, setRequest] = useState<BatchRequest>()
  const [selected, setSelected] = useState<number[]>([])
  const [busy, setBusy] = useState(false)
  useEffect(() => {
    if (!open) return
    form.resetFields()
    setSnapshot(undefined)
    setRequest(undefined)
    void creditSources().then(setActivities)
  }, [open, form])

  async function submit() {
    if (busy) return
    const values = await form.validateFields()
    setBusy(true)
    try {
      if (request) {
        const receipt = await activityBatchCredit(request)
        message.success(`入账 ${receipt.added} 人，跳过 ${receipt.skipped}，待核对 ${receipt.reviewCount}。批次 ${receipt.batchId}`)
        onSuccess?.()
        onClose()
      } else {
        const data = snapshot ? { ...values, sourceIds: selected } : values
        const result = await previewBatch(data)
        if (snapshot && result.allowed) setRequest({ ...data, baseline: result.baseline, operationId: crypto.randomUUID() })
        setSelected(result.items.filter(row => row.status === 'ELIGIBLE').map(row => row.sourceId))
        setSnapshot(result)
      }
    } catch (error) {
      if ((error as { response?: { status?: number } }).response?.status === 409) {
        setSnapshot(undefined)
        setRequest(undefined)
      }
    } finally { setBusy(false) }
  }

  return <Modal title="活动加分" open={open} onCancel={onClose} onOk={submit} confirmLoading={busy}
    okButtonProps={{ disabled: !!snapshot && !selected.length }}
    okText={request ? '确认入账' : snapshot ? '复核所选人员' : '核验签到'}>
    <Form form={form} layout="vertical" disabled={busy || !!snapshot} initialValues={{ credit: 0.5, project: '活动参与' }}>
      <Form.Item label="来源活动" name="sourceActivityId" rules={[{ required: true }]}>
        <Select showSearch optionFilterProp="label" options={activities.map(a => ({ value: a.id, label: a.name + ' #' + a.id }))} />
      </Form.Item>
      <Form.Item label="项目（每人同场限一次）" name="project" rules={[{ required: true, whitespace: true }]}>
        <Input maxLength={100} />
      </Form.Item>
      <Form.Item label="每人分值" name="credit" rules={[{ required: true }]}><InputNumber min={0.01} max={99.99} precision={2} /></Form.Item>
    </Form>
    {snapshot && <>
      <Button disabled={busy} onClick={() => { setRequest(undefined); setSnapshot(undefined) }}>重新选择</Button>
      <p>已选 {selected.length} 人 · 跳过 {snapshot.items.filter(i => i.status === 'SKIP').length} · 待核对 {snapshot.items.filter(i => i.status === 'REVIEW').length}</p>
      {!snapshot.items.length && <Empty description="暂无签到记录" />}
      <div style={{ maxHeight: '34vh', overflow: 'auto' }}>
        {snapshot.items.map(i => <div key={i.sourceId}>
          <Checkbox disabled={busy || !!request || i.status !== 'ELIGIBLE'} checked={selected.includes(i.sourceId)}
            onChange={e => setSelected(old => e.target.checked ? [...old, i.sourceId] : old.filter(id => id !== i.sourceId))}>
            #{i.sourceId} {i.personName ?? '未关联'} {i.studentNo} · {i.reason}
          </Checkbox>
        </div>)}
      </div>
    </>}
  </Modal>
}
