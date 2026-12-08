import { useEffect, useRef, useState } from 'react'
import type { FormInstance } from 'antd'
import { getAuthSessionVersion, useAuthStore } from '@/stores/auth'
import { clearDraftRecovery, readDraftRecovery, useDraftCapture, type ContentDraftFields } from '@/stores/draftRecovery'

interface ContentRecord {
  id: number
  revision?: number | null
  updatedAt: string | null
  status: string
}

function versionOf(record: ContentRecord) {
  return JSON.stringify([record.revision, record.updatedAt, record.status])
}

export function useContentDraft<Fields extends ContentDraftFields, Record extends ContentRecord>(options: {
  path: string
  open: boolean
  form: FormInstance<Fields>
  canCreate: boolean
  edit?: {
    record: Record | null
    canEdit: (record: Record) => boolean
    load: (id: number) => Promise<Record>
  }
  reopen: (record: Record | null) => void
}) {
  const { path, open, form, edit, canCreate } = options
  const record = edit?.record
  const owner = useAuthStore(s => s.user)
  const current = useRef(options)
  current.current = options
  const completed = useRef(false)
  const [fields, setFields] = useState<ContentDraftFields>()
  const [notice, setNotice] = useState('')
  const hasChanges = () => !completed.current && (!!fields || form.isFieldsTouched())

  useDraftCapture(open && (record ? edit?.canEdit(record) : canCreate) ? owner : null, path, () => {
    if (!hasChanges()) return null
    return { kind: 'content', recordId: record?.id, version: record ? versionOf(record) : undefined,
      fields: form.getFieldsValue() }
  })

  useEffect(() => {
    if (!owner || open) return
    const session = getAuthSessionVersion()
    let active = true
    const stillSignedIn = () => active && session === getAuthSessionVersion()
    void readDraftRecovery(owner, path).then(async draft => {
      if (!stillSignedIn() || !draft || draft.kind !== 'content') return
      let fresh: Record | null = null
      try {
        if (draft.recordId !== undefined && current.current.edit) {
          fresh = await current.current.edit.load(draft.recordId)
        }
      } catch {
        if (stillSignedIn()) {
          clearDraftRecovery()
          setNotice('无法核对原稿，上次的未保存草稿未恢复。')
        }
        return
      }
      if (!stillSignedIn()) return
      clearDraftRecovery()
      const allowed = draft.recordId === undefined ? current.current.canCreate
        : !!fresh && fresh.id === draft.recordId && current.current.edit?.canEdit(fresh)
      if (!allowed) {
        setNotice('稿件已不可编辑，上次的未保存草稿未恢复。')
      } else if (fresh && versionOf(fresh) !== draft.version) {
        setNotice('稿件版本已变更，上次的未保存草稿未恢复。')
      } else {
        completed.current = false
        setFields(draft.fields)
        setNotice('已恢复未保存的稿件草稿，请核对后保存。')
        current.current.reopen(fresh)
      }
    })
    return () => { active = false }
  }, [open, owner, path])

  const reset = (closed = false) => {
    completed.current = closed
    setFields(undefined)
    setNotice('')
  }

  return { fields, notice, hasChanges, reset }
}
