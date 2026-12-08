import { useLayoutEffect, useRef } from 'react'
import type { KbDocumentRequest } from '@/api/knowledge'
import type { Dayjs } from 'dayjs'

type Owner = { id: number; orgId: number | null }
type PlanDraft = { kind: 'plan'; activityId: number; version: string; document: Blob }
type KnowledgeDraft = {
  kind: 'knowledge'
  documentId?: number
  updatedAt?: string | null
  fields: Partial<KbDocumentRequest>
}
export interface ContentDraftFields {
  title?: string
  summary?: string
  subtitle?: string
  content?: string
  coverUrl?: string
  activityId?: number
  authorId?: number
  articleType?: string
  deadline?: Dayjs
  imageUrls?: string[]
  important?: boolean
  requireConfirmation?: boolean
  audienceAll?: boolean
  audienceUserIds?: number[]
}
type ContentDraft = {
  kind: 'content'
  recordId?: number
  version?: string
  fields: ContentDraftFields
}
type Draft = PlanDraft | KnowledgeDraft | ContentDraft
type Capture = () => Draft | Promise<Draft> | null

const RETENTION_MS = 15 * 60_000
const CAPTURE_LIMIT_MS = 8000
let active: { owner: Owner; path: string; capture: Capture } | undefined
let retained: { owner: Owner; path: string; expiresAt: number; draft: Promise<Draft | null> } | undefined
let timer: ReturnType<typeof setTimeout> | undefined

function sameOwner(a: Owner, b: Owner) {
  return a.id === b.id && a.orgId === b.orgId
}

export function registerDraftCapture(owner: Owner, path: string, capture: Capture) {
  const editor = { owner, path, capture }
  active = editor
  return () => { if (active === editor) active = undefined }
}

export function useDraftCapture(owner: Owner | null, path: string, capture: Capture) {
  const callback = useRef(capture)
  callback.current = capture
  useLayoutEffect(() => {
    if (owner) return registerDraftCapture(owner, path, () => callback.current())
  }, [owner, path])
}

export function clearDraftRecovery() {
  clearTimeout(timer)
  retained = undefined
}

export function retainDraftOnExpiry(owner: Owner) {
  if (!active || !sameOwner(active.owner, owner)) return false
  const { capture, path } = active
  let draft: ReturnType<Capture>
  try { draft = capture() } catch { return false }
  if (!draft) return false
  clearDraftRecovery()
  const snapshot = new Promise<Draft | null>(resolve => {
    const limit = setTimeout(() => resolve(null), CAPTURE_LIMIT_MS)
    const finish = (value: Draft | null) => { clearTimeout(limit); resolve(value) }
    void Promise.resolve(draft).then(finish, () => finish(null))
  })
  retained = {
    owner: { id: owner.id, orgId: owner.orgId },
    path,
    expiresAt: Date.now() + RETENTION_MS,
    draft: snapshot,
  }
  timer = setTimeout(clearDraftRecovery, RETENTION_MS)
  return true
}

export function hasDraftRecovery() {
  if (retained && Date.now() >= retained.expiresAt) clearDraftRecovery()
  return !!retained
}

export function draftReturnPath(owner: Owner) {
  if (retained && (!sameOwner(retained.owner, owner) || Date.now() >= retained.expiresAt)) clearDraftRecovery()
  return retained?.path
}

export async function readDraftRecovery(owner: Owner, path: string): Promise<Draft | null | undefined> {
  if (!retained || path !== draftReturnPath(owner)) return
  const entry = retained
  const draft = await entry.draft
  if (retained !== entry || path !== draftReturnPath(owner)) return
  return draft
}
