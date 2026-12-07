import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { App, Button } from 'antd'
import { loadPlanHandoff, transferPlan, type PlanHandoffOptions } from '@/api/plan'

export default function PlanHandoffButton({ activityId, onTransferred }: {
  activityId: number
  onTransferred: (signal: AbortSignal) => Promise<void>
}) {
  const { message } = App.useApp()
  const dialog = useRef<HTMLDialogElement>(null)
  const request = useRef<AbortController | null>(null)
  const submission = useRef<AbortController | null>(null)
  const title = useId()
  const recipientLabel = useId()
  const [options, setOptions] = useState<PlanHandoffOptions>()
  const [recipient, setRecipient] = useState('')
  const [loading, setLoading] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => () => {
    request.current?.abort()
    submission.current?.abort()
  }, [])

  const load = async () => {
    request.current?.abort()
    const controller = new AbortController()
    request.current = controller
    setLoading(true)
    setOptions(undefined)
    setRecipient('')
    setError('')
    try {
      const data = await loadPlanHandoff(activityId, controller.signal)
      if (!controller.signal.aborted) setOptions(data)
    } catch {
      if (!controller.signal.aborted) setError('无法读取接收人，请重试。')
    } finally {
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!options || !recipient || submission.current) return
    const controller = new AbortController()
    submission.current = controller
    setSaving(true)
    try {
      await transferPlan(activityId, {
        expectedPlanId: options.planId,
        expectedRevision: options.revision,
        recipientId: Number(recipient),
      }, controller.signal)
      if (controller.signal.aborted) return
      dialog.current?.close()
      message.success('策划书已交接')
      await onTransferred(controller.signal).catch(() => {
        if (!controller.signal.aborted) message.warning('请刷新页面查看最新负责人')
      })
    } catch {
      if (controller.signal.aborted) return
      setOptions(undefined)
      setError('交接未完成。请重新读取最新负责人和接收人后再试。')
    } finally {
      submission.current = null
      if (!controller.signal.aborted) setSaving(false)
    }
  }

  return <>
    <Button onClick={() => {
      dialog.current?.showModal()
      void load()
    }}>交接策划书</Button>
    <dialog ref={dialog} className="activity-plan-handoff" aria-labelledby={title}
      onCancel={(event) => { if (saving) event.preventDefault() }}
      onClose={() => request.current?.abort()}>
      <form onSubmit={submit}>
        <h2 id={title}>交接策划书</h2>
        <p>接收人会管理这个活动的整条策划版本链。已有作者和审核记录会保留。</p>
        {loading && <p role="status">正在读取接收人…</p>}
        {error && <p role="alert">{error} <Button type="link" onClick={() => void load()}>重新读取</Button></p>}
        {options && <div className="activity-plan-handoff-field">
          <p>当前负责人 {options.currentManager ?? '未记录'}</p>
          <label htmlFor={recipientLabel}>接收人</label>
          <select id={recipientLabel} value={recipient} onChange={(event) => setRecipient(event.target.value)}
            disabled={saving || options.recipients.length === 0} required>
            <option value="">{options.recipients.length ? '请选择接收人' : '暂无符合条件的接收人'}</option>
            {options.recipients.map((user) => <option key={user.id} value={user.id}>
              {user.name}{user.department ? ` · ${user.department}` : ''}
            </option>)}
          </select>
        </div>}
        <div className="activity-plan-handoff-actions">
          <Button autoFocus disabled={saving} onClick={() => dialog.current?.close()}>取消</Button>
          <Button type="primary" htmlType="submit" loading={saving} disabled={!options || !recipient}>确认交接</Button>
        </div>
      </form>
    </dialog>
  </>
}
